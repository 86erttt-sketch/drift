package com.example.shutoku

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Конвейер ночной постобработки OpenGL ES 3.0:
 * - Полное разделение цветокоррекции/tonemapping (MED/HIGH/ULTRA) и Bloom (HIGH/ULTRA):
 *   при отключённом Bloom буферы пирамиды не выделяются и не рендерятся, но единая экспозиция,
 *   контраст, виньетка и ACES работают одинаково на всех пресетах
 * - Эффективный формат HDR-буфера: приоритетно 32-бит GL_R11F_G11F_B10F (вдвое меньше трафика памяти),
 *   фолбек GL_RGBA16F, и безопасный LDR-режим GL_RGBA8 (без записи линейного HDR в 8 бит и без двойной гаммы)
 * - Многоступенчатый пирамидальный Bloom (3 уровня HIGH / 4 уровня ULTRA) с 4-tap box + Karis-average
 *   против мерцания тонких фар и вывесок и мягким tent-upsample
 * - Плавное затухание локальной резкости CAS-lite при активации speedFx
 */
class PostProcessor {
    companion object {
        private const val MAX_BLOOM_MIPS = 4
        private const val FMT_R11G11B10F = 0
        private const val FMT_RGBA16F = 1
        private const val FMT_RGBA8 = 2
    }

    private var quadVao = 0
    private var quadVbo = 0

    private var brightDownProg = 0
    private var uBrightScene = 0
    private var uBrightSrcTexel = 0
    private var uBrightStepScale = 0
    private var uBrightThreshold = 0
    private var uBrightKnee = 0
    private var uBrightIsHdr = 0

    private var downProg = 0
    private var uDownTex = 0
    private var uDownSrcTexel = 0

    private var upProg = 0
    private var uUpTex = 0
    private var uUpSrcTexel = 0
    private var uUpWeight = 0

    private var compProg = 0
    private var uCompScene = 0
    private var uCompBloom = 0
    private var uCompBloomStr = 0
    private var uCompExposure = 0
    private var uCompContrast = 0
    private var uCompVignette = 0
    private var uCompSpeedFx = 0
    private var uCompSharpen = 0
    private var uCompTexelSize = 0
    private var uCompIsHdr = 0

    private var sceneFbo = 0
    private var sceneColorTex = 0
    private var sceneDepthRb = 0

    private val bloomFbos = IntArray(MAX_BLOOM_MIPS)
    private val bloomTexs = IntArray(MAX_BLOOM_MIPS)
    private val bloomWidths = IntArray(MAX_BLOOM_MIPS)
    private val bloomHeights = IntArray(MAX_BLOOM_MIPS)
    private var allocatedBloomLevels = 0

    private val invDepthOnly = intArrayOf(GLES30.GL_DEPTH_ATTACHMENT)
    private val invColorOnly = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0)
    private val invColorDepth = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_DEPTH_ATTACHMENT)

    private var width = 0
    private var height = 0
    private var displayWidth = 0
    private var displayHeight = 0
    private var currentMaxShortSide = 0
    private var currentLdrOnly = false
    private var currentNeedBloom = false
    private var currentHalfRes = false
    private var currentBloomLevels = 0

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

    // Анти-фликер prefilter + 4-tap bilinear box downsample + Karis average + мягкая компрессия пиков
    private val brightDownFS = """#version 300 es
precision highp float;
in vec2 vUv;
uniform highp sampler2D uScene;
uniform vec2 uSrcTexel;
uniform float uStepScale;
uniform float uThreshold;
uniform float uKnee;
uniform float uIsHdr;
out vec4 outColor;

vec3 extractBloomSample(vec3 raw) {
    vec3 c = (uIsHdr > 0.5) ? max(raw, vec3(0.0)) : pow(max(raw, vec3(0.0)), vec3(2.2));
    // Мягкая компрессия экстремальных пиков (искры, стопы, лампы) без потери цвета и белой засветки
    float pk = max(max(c.r, c.g), c.b);
    if (pk > 2.5) {
        float compressed = 2.5 + (pk - 2.5) / (1.0 + (pk - 2.5) * 0.45);
        c *= compressed / pk;
        pk = compressed;
    }
    float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
    float energy = pk * 0.76 + luma * 0.24;
    float soft = clamp(energy - uThreshold + uKnee, 0.0, 2.0 * uKnee);
    soft = (soft * soft) / (4.0 * uKnee + 0.0001);
    float contrib = max(soft, energy - uThreshold) / max(energy, 0.001);
    return c * clamp(contrib, 0.0, 1.05);
}

void main() {
    vec2 off = uSrcTexel * uStepScale;
    vec3 s0 = extractBloomSample(texture(uScene, vUv + vec2(-off.x, -off.y)).rgb);
    vec3 s1 = extractBloomSample(texture(uScene, vUv + vec2( off.x, -off.y)).rgb);
    vec3 s2 = extractBloomSample(texture(uScene, vUv + vec2(-off.x,  off.y)).rgb);
    vec3 s3 = extractBloomSample(texture(uScene, vUv + vec2( off.x,  off.y)).rgb);

    // Karis average подавляет мерцание одиночных ярких пикселей в движении
    float w0 = 1.0 / (1.0 + dot(s0, vec3(0.2126, 0.7152, 0.0722)));
    float w1 = 1.0 / (1.0 + dot(s1, vec3(0.2126, 0.7152, 0.0722)));
    float w2 = 1.0 / (1.0 + dot(s2, vec3(0.2126, 0.7152, 0.0722)));
    float w3 = 1.0 / (1.0 + dot(s3, vec3(0.2126, 0.7152, 0.0722)));
    vec3 res = (s0 * w0 + s1 * w1 + s2 * w2 + s3 * w3) / max(w0 + w1 + w2 + w3, 0.0001);
    outColor = vec4(res, 1.0);
}
"""

    // 5-tap сглаживающий downsample между уровнями пирамиды (убирает сетку и ступеньки)
    private val downFS = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform mediump sampler2D uTex;
uniform vec2 uSrcTexel;
out vec4 outColor;
void main() {
    vec3 c = texture(uTex, vUv).rgb * 0.25;
    vec3 c0 = texture(uTex, vUv + vec2(-uSrcTexel.x, -uSrcTexel.y)).rgb;
    vec3 c1 = texture(uTex, vUv + vec2( uSrcTexel.x, -uSrcTexel.y)).rgb;
    vec3 c2 = texture(uTex, vUv + vec2(-uSrcTexel.x,  uSrcTexel.y)).rgb;
    vec3 c3 = texture(uTex, vUv + vec2( uSrcTexel.x,  uSrcTexel.y)).rgb;
    outColor = vec4(c + (c0 + c1 + c2 + c3) * 0.1875, 1.0);
}
"""

    // Мягкий 4-tap tent upsample с аддитивным накоплением в более крупный уровень пирамиды
    private val upFS = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform mediump sampler2D uTex;
uniform vec2 uSrcTexel;
uniform float uWeight;
out vec4 outColor;
void main() {
    vec2 d = uSrcTexel * 1.15;
    vec3 sum = texture(uTex, vUv + vec2(-d.x, -d.y)).rgb;
    sum += texture(uTex, vUv + vec2( d.x, -d.y)).rgb;
    sum += texture(uTex, vUv + vec2(-d.x,  d.y)).rgb;
    sum += texture(uTex, vUv + vec2( d.x,  d.y)).rgb;
    outColor = vec4(sum * 0.25 * uWeight, 1.0);
}
"""

    private val compFS = """#version 300 es
precision highp float;
in vec2 vUv;
uniform highp sampler2D uScene;
uniform mediump sampler2D uBloom;
uniform float uBloomStr;
uniform vec3 uExposure;
uniform float uContrast;
uniform float uVignette;
uniform float uSpeedFx;
uniform float uSharpen;
uniform vec2 uTexelSize;
uniform float uIsHdr;
out vec4 outColor;

${NightShader.DISPLAY}

void main() {
    vec2 fromCenter = vUv - vec2(0.5);
    float dist = length(fromCenter);

    vec3 sceneCol;
    if (uSpeedFx > 0.01) {
        vec2 dir = fromCenter * (uSpeedFx * dist * 0.010);
        vec3 s0 = texture(uScene, vUv).rgb;
        vec3 s1 = texture(uScene, vUv - dir).rgb;
        vec3 s2 = texture(uScene, vUv - dir * 2.0).rgb;
        sceneCol = s0 * 0.64 + s1 * 0.24 + s2 * 0.12;
    } else {
        sceneCol = texture(uScene, vUv).rgb;
    }

    // Плавное затухание резкости CAS-lite с ростом speedFx (без резкого щелчка на 118 км/ч)
    float effSharpen = uSharpen * (1.0 - smoothstep(0.0, 0.35, uSpeedFx));
    if (effSharpen > 0.005) {
        vec3 nN = texture(uScene, vUv + vec2(0.0, uTexelSize.y)).rgb;
        vec3 nS = texture(uScene, vUv - vec2(0.0, uTexelSize.y)).rgb;
        vec3 nE = texture(uScene, vUv + vec2(uTexelSize.x, 0.0)).rgb;
        vec3 nW = texture(uScene, vUv - vec2(uTexelSize.x, 0.0)).rgb;
        vec3 blurCross = (nN + nS + nE + nW) * 0.25;
        // Снижаем усиление на границах ярких вывесок и в глубоких тенях.
        vec3 lo = min(sceneCol, min(min(nN, nS), min(nE, nW)));
        vec3 hi = max(sceneCol, max(max(nN, nS), max(nE, nW)));
        vec3 spanRgb = hi - lo;
        float edge = max(spanRgb.r, max(spanRgb.g, spanRgb.b));
        float level = max(sceneCol.r, max(sceneCol.g, sceneCol.b));
        float weight = (0.02 + level) / (0.02 + level + 1.6 * edge);
        vec3 limit = 0.12 * sceneCol + vec3(0.0008);
        vec3 delta = (sceneCol - blurCross) * (effSharpen * weight);
        sceneCol = max(vec3(0.0), sceneCol + clamp(delta, -limit, limit));
    }

    float vig = 1.0 - smoothstep(0.32, 0.81, dist) * (uVignette + uSpeedFx * 0.045);
    vec3 col;

    if (uIsHdr > 0.5) {
        vec3 bloomCol = (uBloomStr > 0.001) ? texture(uBloom, vUv).rgb * uBloomStr : vec3(0.0);
        col = nightDisplay(sceneCol + bloomCol, uExposure, uContrast) * vig;
        col += nightDither(gl_FragCoord.xy);
    } else {
        // RGBA8 уже содержит цвет после nightDisplay и дизеринг.
        col = sceneCol;
        if (uBloomStr > 0.001) {
            vec3 glow = pow(max(texture(uBloom, vUv).rgb, vec3(0.0)), vec3(1.0 / 2.2));
            col += glow * uBloomStr * (1.0 - col);
        }
        col *= vig;
    }
    col = clamp(col, 0.0, 1.0);
    outColor = vec4(col, 1.0);
}
"""

    /**
     * Сброс всех OpenGL-дескрипторов после потери EGL-контекста (без вызовов glDelete*).
     */
    fun resetGlHandles() {
        quadVao = 0
        quadVbo = 0
        brightDownProg = 0
        uBrightScene = 0
        uBrightSrcTexel = 0
        uBrightStepScale = 0
        uBrightThreshold = 0
        uBrightKnee = 0
        uBrightIsHdr = 0
        downProg = 0
        uDownTex = 0
        uDownSrcTexel = 0
        upProg = 0
        uUpTex = 0
        uUpSrcTexel = 0
        uUpWeight = 0
        compProg = 0
        uCompScene = 0
        uCompBloom = 0
        uCompBloomStr = 0
        uCompExposure = 0
        uCompContrast = 0
        uCompVignette = 0
        uCompSpeedFx = 0
        uCompSharpen = 0
        uCompTexelSize = 0
        uCompIsHdr = 0
        sceneFbo = 0
        sceneColorTex = 0
        sceneDepthRb = 0
        for (i in 0 until MAX_BLOOM_MIPS) {
            bloomFbos[i] = 0
            bloomTexs[i] = 0
            bloomWidths[i] = 0
            bloomHeights[i] = 0
        }
        allocatedBloomLevels = 0
        width = 0
        height = 0
        displayWidth = 0
        displayHeight = 0
        currentMaxShortSide = 0
        currentLdrOnly = false
        currentNeedBloom = false
        currentHalfRes = false
        currentBloomLevels = 0
        ready = false
        isHdrFbo = false
    }

    fun init(linkProgram: (String, String) -> Int) {
        resetGlHandles()
        brightDownProg = linkProgram(quadVS, brightDownFS)
        uBrightScene = GLES30.glGetUniformLocation(brightDownProg, "uScene")
        uBrightSrcTexel = GLES30.glGetUniformLocation(brightDownProg, "uSrcTexel")
        uBrightStepScale = GLES30.glGetUniformLocation(brightDownProg, "uStepScale")
        uBrightThreshold = GLES30.glGetUniformLocation(brightDownProg, "uThreshold")
        uBrightKnee = GLES30.glGetUniformLocation(brightDownProg, "uKnee")
        uBrightIsHdr = GLES30.glGetUniformLocation(brightDownProg, "uIsHdr")

        downProg = linkProgram(quadVS, downFS)
        uDownTex = GLES30.glGetUniformLocation(downProg, "uTex")
        uDownSrcTexel = GLES30.glGetUniformLocation(downProg, "uSrcTexel")

        upProg = linkProgram(quadVS, upFS)
        uUpTex = GLES30.glGetUniformLocation(upProg, "uTex")
        uUpSrcTexel = GLES30.glGetUniformLocation(upProg, "uSrcTexel")
        uUpWeight = GLES30.glGetUniformLocation(upProg, "uWeight")

        compProg = linkProgram(quadVS, compFS)
        uCompScene = GLES30.glGetUniformLocation(compProg, "uScene")
        uCompBloom = GLES30.glGetUniformLocation(compProg, "uBloom")
        uCompBloomStr = GLES30.glGetUniformLocation(compProg, "uBloomStr")
        uCompExposure = GLES30.glGetUniformLocation(compProg, "uExposure")
        uCompContrast = GLES30.glGetUniformLocation(compProg, "uContrast")
        uCompVignette = GLES30.glGetUniformLocation(compProg, "uVignette")
        uCompSpeedFx = GLES30.glGetUniformLocation(compProg, "uSpeedFx")
        uCompSharpen = GLES30.glGetUniformLocation(compProg, "uSharpen")
        uCompTexelSize = GLES30.glGetUniformLocation(compProg, "uTexelSize")
        uCompIsHdr = GLES30.glGetUniformLocation(compProg, "uIsHdr")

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

    fun resize(
        w: Int,
        h: Int,
        needBloom: Boolean = currentNeedBloom,
        halfResBloom: Boolean = currentHalfRes,
        bloomLevels: Int = currentBloomLevels,
        maxShortSide: Int = 0,
        ldrOnly: Boolean = false
    ) {
        if (w <= 0 || h <= 0) return
        if (quadVao == 0 || brightDownProg == 0 || downProg == 0 || upProg == 0 || compProg == 0) {
            ready = false
            return
        }
        val clampedLevels = if (needBloom) bloomLevels.coerceIn(2, MAX_BLOOM_MIPS) else 0
        val shortSide = min(w, h)
        val scale = if (maxShortSide > 0 && shortSide > maxShortSide) maxShortSide.toFloat() / shortSide.toFloat() else 1f
        val rw = max(320, ((w * scale).toInt() and 0x7FFFFFFE))
        val rh = max(240, ((h * scale).toInt() and 0x7FFFFFFE))

        if (
            rw == width &&
            rh == height &&
            w == displayWidth &&
            h == displayHeight &&
            maxShortSide == currentMaxShortSide &&
            ldrOnly == currentLdrOnly &&
            needBloom == currentNeedBloom &&
            halfResBloom == currentHalfRes &&
            clampedLevels == currentBloomLevels &&
            ready &&
            sceneFbo != 0 &&
            sceneColorTex != 0
        ) {
            return
        }

        releaseTargets()
        width = rw
        height = rh
        displayWidth = w
        displayHeight = h
        currentMaxShortSide = maxShortSide
        currentLdrOnly = ldrOnly
        currentNeedBloom = needBloom
        currentHalfRes = halfResBloom
        currentBloomLevels = clampedLevels

        val ext = GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: ""
        val hasColorBufferFloat = ext.contains("EXT_color_buffer_float")
        val hasColorBufferHalfFloat = ext.contains("EXT_color_buffer_half_float")

        var createdHdr = false
        if (!ldrOnly && hasColorBufferFloat) {
            if (createAllFbos(FMT_R11G11B10F, clampedLevels, halfResBloom)) {
                createdHdr = true
            } else {
                releaseTargets()
                width = rw; height = rh; displayWidth = w; displayHeight = h
                currentMaxShortSide = maxShortSide; currentNeedBloom = needBloom
                currentHalfRes = halfResBloom; currentBloomLevels = clampedLevels
            }
        }
        if (!ldrOnly && !createdHdr && (hasColorBufferFloat || hasColorBufferHalfFloat)) {
            if (createAllFbos(FMT_RGBA16F, clampedLevels, halfResBloom)) {
                createdHdr = true
            } else {
                releaseTargets()
                width = rw; height = rh; displayWidth = w; displayHeight = h
                currentMaxShortSide = maxShortSide; currentNeedBloom = needBloom
                currentHalfRes = halfResBloom; currentBloomLevels = clampedLevels
            }
        }

        if (createdHdr) {
            isHdrFbo = true
            ready = true
        } else if (createAllFbos(FMT_RGBA8, clampedLevels, halfResBloom)) {
            isHdrFbo = false
            ready = true
        } else {
            releaseTargets()
            isHdrFbo = false
            ready = false
        }
    }

    private fun createColorTex(w: Int, h: Int, fmtMode: Int): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        if (id == 0) return 0
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        val internalFmt: Int
        val format: Int
        val dataType: Int
        when (fmtMode) {
            FMT_R11G11B10F -> {
                internalFmt = GLES30.GL_R11F_G11F_B10F
                format = GLES30.GL_RGB
                dataType = GLES30.GL_HALF_FLOAT
            }
            FMT_RGBA16F -> {
                internalFmt = GLES30.GL_RGBA16F
                format = GLES30.GL_RGBA
                dataType = GLES30.GL_HALF_FLOAT
            }
            else -> {
                internalFmt = GLES30.GL_RGBA8
                format = GLES30.GL_RGBA
                dataType = GLES30.GL_UNSIGNED_BYTE
            }
        }
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internalFmt, w, h, 0, format, dataType, null as java.nio.Buffer?)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return id
    }

    private fun createAllFbos(fmtMode: Int, bloomLevels: Int, halfResBloom: Boolean): Boolean {
        val sceneFboArr = IntArray(1)
        GLES30.glGenFramebuffers(1, sceneFboArr, 0)
        sceneFbo = sceneFboArr[0]
        if (sceneFbo == 0) return false

        sceneColorTex = createColorTex(width, height, fmtMode)
        val rbs = IntArray(1)
        GLES30.glGenRenderbuffers(1, rbs, 0)
        sceneDepthRb = rbs[0]
        if (sceneColorTex == 0 || sceneDepthRb == 0) return false

        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, sceneDepthRb)
        GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_DEPTH_COMPONENT24, width, height)
        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, 0)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, sceneFbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, sceneColorTex, 0)
        GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, sceneDepthRb)
        val okScene = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE
        if (!okScene) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            return false
        }

        allocatedBloomLevels = 0
        if (bloomLevels > 0) {
            val baseDiv = if (halfResBloom) 2 else 4
            var mw = max(32, width / baseDiv)
            var mh = max(32, height / baseDiv)
            val tmpFbo = IntArray(1)
            for (i in 0 until bloomLevels) {
                GLES30.glGenFramebuffers(1, tmpFbo, 0)
                val bf = tmpFbo[0]
                if (bf == 0) {
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                    return false
                }
                val bt = createColorTex(mw, mh, fmtMode)
                if (bt == 0) {
                    bloomFbos[i] = bf
                    allocatedBloomLevels = i + 1
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                    return false
                }
                bloomFbos[i] = bf
                bloomTexs[i] = bt
                bloomWidths[i] = mw
                bloomHeights[i] = mh
                allocatedBloomLevels = i + 1

                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bf)
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, bt, 0)
                if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                    return false
                }
                mw = max(16, mw / 2)
                mh = max(16, mh / 2)
            }
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        return true
    }

    fun beginScene() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, sceneFbo)
        GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, 2, invColorDepth, 0)
        GLES30.glViewport(0, 0, width, height)
    }

    fun endSceneAndPresent(
        bloomEnabled: Boolean,
        bloomStrength: Float,
        bloomThreshold: Float,
        exposure: FloatArray,
        contrast: Float,
        vignetteStrength: Float,
        speedFx: Float,
        sharpenStrength: Float = 0f
    ) {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glBindVertexArray(quadVao)

        // TBDR (Adreno/Mali): отбрасываем 24-битный буфер глубины сцены, чтобы GPU не сбрасывал ~14 МБ глубины в DRAM каждый кадр
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, sceneFbo)
        GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, 1, invDepthOnly, 0)

        val runBloom = bloomEnabled && bloomStrength > 0.001f && allocatedBloomLevels >= 2 && bloomTexs[0] != 0
        if (runBloom) {
            // 1. Prefilter + 4-tap bilinear box + Karis-average downsample -> mip 0
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bloomFbos[0])
            GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, 1, invColorOnly, 0)
            GLES30.glViewport(0, 0, bloomWidths[0], bloomHeights[0])
            GLES30.glUseProgram(brightDownProg)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sceneColorTex)
            GLES30.glUniform1i(uBrightScene, 0)
            GLES30.glUniform2f(uBrightSrcTexel, 1f / max(1, width), 1f / max(1, height))
            // 1.0 для 1/4 экрана покрывает ровно 4x4 пикселя; 0.75 для 1/2 мягко фильтрует 2x2+соседи
            GLES30.glUniform1f(uBrightStepScale, if (currentHalfRes) 0.75f else 1.0f)
            GLES30.glUniform1f(uBrightThreshold, if (isHdrFbo) bloomThreshold else 0.78f)
            GLES30.glUniform1f(uBrightKnee, if (isHdrFbo) 0.26f else 0.14f)
            GLES30.glUniform1f(uBrightIsHdr, if (isHdrFbo) 1f else 0f)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

            // 2. Прогрессивный downsample вниз по пирамиде
            GLES30.glUseProgram(downProg)
            GLES30.glUniform1i(uDownTex, 0)
            for (i in 1 until allocatedBloomLevels) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bloomFbos[i])
                GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, 1, invColorOnly, 0)
                GLES30.glViewport(0, 0, bloomWidths[i], bloomHeights[i])
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bloomTexs[i - 1])
                GLES30.glUniform2f(uDownSrcTexel, 1f / max(1, bloomWidths[i - 1]), 1f / max(1, bloomHeights[i - 1]))
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            }

            // 3. Аддитивный tent-upsample обратно в mip 0 (чёткое ядро + плавный дальний ореол)
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
            GLES30.glUseProgram(upProg)
            GLES30.glUniform1i(uUpTex, 0)
            for (i in allocatedBloomLevels - 1 downTo 1) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bloomFbos[i - 1])
                GLES30.glViewport(0, 0, bloomWidths[i - 1], bloomHeights[i - 1])
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bloomTexs[i])
                GLES30.glUniform2f(uUpSrcTexel, 1f / max(1, bloomWidths[i]), 1f / max(1, bloomHeights[i]))
                GLES30.glUniform1f(uUpWeight, if (i == 1) 0.48f else 0.34f)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            }
            GLES30.glDisable(GLES30.GL_BLEND)
        }

        // 4. Финальный композитинг, экспозиция, ACES, контраст, виньетка и единственная гамма-коррекция в нативное разрешение экрана
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, max(1, displayWidth), max(1, displayHeight))
        GLES30.glUseProgram(compProg)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sceneColorTex)
        GLES30.glUniform1i(uCompScene, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, if (runBloom) bloomTexs[0] else sceneColorTex)
        GLES30.glUniform1i(uCompBloom, 1)
        GLES30.glUniform1f(uCompBloomStr, if (runBloom) bloomStrength else 0f)
        GLES30.glUniform3fv(uCompExposure, 1, exposure, 0)
        GLES30.glUniform1f(uCompContrast, contrast)
        GLES30.glUniform1f(uCompVignette, vignetteStrength)
        GLES30.glUniform1f(uCompSpeedFx, speedFx)
        GLES30.glUniform1f(uCompSharpen, sharpenStrength)
        GLES30.glUniform2f(uCompTexelSize, 1f / max(1, width), 1f / max(1, height))
        GLES30.glUniform1f(uCompIsHdr, if (isHdrFbo) 1f else 0f)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindVertexArray(0)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    fun releaseTargets() {
        val fboList = ArrayList<Int>(MAX_BLOOM_MIPS + 1)
        val texList = ArrayList<Int>(MAX_BLOOM_MIPS + 1)
        if (sceneFbo != 0) fboList.add(sceneFbo)
        if (sceneColorTex != 0) texList.add(sceneColorTex)
        for (i in 0 until MAX_BLOOM_MIPS) {
            if (bloomFbos[i] != 0) fboList.add(bloomFbos[i])
            if (bloomTexs[i] != 0) texList.add(bloomTexs[i])
            bloomFbos[i] = 0
            bloomTexs[i] = 0
            bloomWidths[i] = 0
            bloomHeights[i] = 0
        }
        if (fboList.isNotEmpty()) {
            val arr = fboList.toIntArray()
            GLES30.glDeleteFramebuffers(arr.size, arr, 0)
        }
        if (texList.isNotEmpty()) {
            val arr = texList.toIntArray()
            GLES30.glDeleteTextures(arr.size, arr, 0)
        }
        if (sceneDepthRb != 0) {
            GLES30.glDeleteRenderbuffers(1, intArrayOf(sceneDepthRb), 0)
        }
        sceneFbo = 0
        sceneColorTex = 0
        sceneDepthRb = 0
        allocatedBloomLevels = 0
        width = 0
        height = 0
        displayWidth = 0
        displayHeight = 0
        currentMaxShortSide = 0
        currentLdrOnly = false
        currentNeedBloom = false
        currentHalfRes = false
        currentBloomLevels = 0
        ready = false
        isHdrFbo = false
    }
}

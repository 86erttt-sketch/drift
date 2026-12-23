package com.example.shutoku

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Реалистичный визуальный эффект коротких синих вспышек пламени из выхлопной трубы автомобиля.
 * Локальная точка выхлопа задаётся индивидуально под выбранную модель (Skyline R34 / Mazda RX-7).
 */
class ExhaustFlameEffect {
    private var prog = 0
    private var uVP = 0
    private var uCarModel = 0
    private var uIntensity = 0
    private var uLength = 0
    private var uRadiusScale = 0
    private var uTipLocal = 0
    private var uTime = 0
    private var uHdr = 0

    private var vao = 0
    private var vbo = 0

    private var prevGear = 1
    private var prevGas = false
    private var revPopCooldown = 0f
    private var overrunPopsLeft = 0
    private var overrunTimer = 0f

    private var activeFlashAge = 0f
    private var activeFlashDur = 0f
    private var activeFlashPeak = 0f
    private var activeFlashLen = 0.65f
    private var throttleFlame = 0f
    private var flamePhase = 0f
    private var rng = 987654321

    var flameIntensity: Float = 0f
        private set
    val currentFlameLength: Float
        get() = activeFlashLen
    var worldTipX: Float = 0f
        private set
    var worldTipY: Float = 0f
        private set
    var worldTipZ: Float = 0f
        private set

    private var tipLocalX = 0.409f
    private var tipLocalY = 0.303f
    private var tipLocalZ = -2.223f
    private var tipLocalXs = floatArrayOf(0.409f)
    private var flameRadiusScale = 1.0f

    fun setExhaustTip(x: Float, y: Float, z: Float) {
        tipLocalX = x; tipLocalY = y; tipLocalZ = z
        tipLocalXs = floatArrayOf(x)
        flameRadiusScale = 1.0f
    }

    fun setExhaustTips(xs: FloatArray, y: Float, z: Float, radiusScale: Float = 1.0f) {
        val validXs = if (xs.isNotEmpty()) xs.copyOf() else floatArrayOf(0f)
        tipLocalXs = validXs
        var sumX = 0f
        for (v in validXs) sumX += v
        tipLocalX = sumX / validXs.size
        tipLocalY = y
        tipLocalZ = z
        flameRadiusScale = radiusScale
    }

    private val vs = """#version 300 es
uniform mat4 uVP;
uniform mat4 uCarModel;
uniform float uLength;
uniform float uRadiusScale;
uniform float uTime;
uniform vec3 uTipLocal;
layout(location = 0) in vec3 aLocalPos;
layout(location = 1) in vec2 aUv;
out vec2 vUv;
void main() {
    vUv = aUv;
    float flutter = sin(uTime * 85.0 + aLocalPos.z * 14.0) * 0.018 * uRadiusScale * aLocalPos.z;
    vec3 p = vec3(
        uTipLocal.x + aLocalPos.x * uRadiusScale + flutter,
        uTipLocal.y + aLocalPos.y * uRadiusScale + flutter * 0.6,
        uTipLocal.z - aLocalPos.z * uLength
    );
    gl_Position = uVP * (uCarModel * vec4(p, 1.0));
}
"""

    private val fs = """#version 300 es
precision highp float;
in vec2 vUv;
uniform float uIntensity;
uniform highp float uTime;
uniform float uHdr;
out vec4 outColor;

void main() {
    float v = clamp(vUv.y, 0.0, 1.0);
    float u = abs(vUv.x);

    float turb = 0.88 + 0.12 * sin(v * 22.0 - uTime * 75.0) * cos(u * 6.0 + uTime * 40.0);
    float widthProfile = mix(0.68, 1.0, smoothstep(0.0, 0.16, v)) * pow(max(0.0, 1.0 - v), 0.72) * turb;
    // У самого кончика ширина стремится к нулю. Границы smoothstep всегда возрастают.
    float r = u / max(widthProfile, 0.001);
    float radial = 1.0 - smoothstep(0.045, 1.0, r);
    float tipFade = smoothstep(0.0, 0.055, v) * (1.0 - smoothstep(0.22, 1.0, v));
    float shape = radial * tipFade;
    if (shape < 0.01) discard;

    float core = (1.0 - smoothstep(0.0, 0.49, r)) * (1.0 - smoothstep(0.08, 0.59, v));
    vec3 blue = mix(vec3(0.052, 0.13, 0.86), vec3(0.12, 0.52, 1.0), radial * (1.0 - v));
    vec3 col = mix(blue, vec3(0.72, 0.90, 1.0), core);
    float boost = uIntensity * (uHdr > 0.5 ? 2.45 + 0.68 * core : 1.55);
    outColor = vec4(col * boost, clamp(shape * uIntensity * 0.89, 0.0, 1.0));
}
"""

    private fun nextRand(): Float {
        var x = rng
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        rng = x
        return ((x and 0x7FFFFFFF) / 2147483647f)
    }

    /**
     * Сброс OpenGL-дескрипторов после потери EGL-контекста (без вызовов glDelete*).
     */
    fun resetGlHandles() {
        prog = 0
        vao = 0
        vbo = 0
    }

    fun init(linkProgram: (String, String) -> Int) {
        resetGlHandles()
        prog = linkProgram(vs, fs)
        uVP = GLES30.glGetUniformLocation(prog, "uVP")
        uCarModel = GLES30.glGetUniformLocation(prog, "uCarModel")
        uIntensity = GLES30.glGetUniformLocation(prog, "uIntensity")
        uLength = GLES30.glGetUniformLocation(prog, "uLength")
        uRadiusScale = GLES30.glGetUniformLocation(prog, "uRadiusScale")
        uTipLocal = GLES30.glGetUniformLocation(prog, "uTipLocal")
        uTime = GLES30.glGetUniformLocation(prog, "uTime")
        uHdr = GLES30.glGetUniformLocation(prog, "uHdr")

        val r = 0.076f
        val verts = FloatArray(3 * 6 * 5)
        var o = 0
        val angles = floatArrayOf(0f, 1.0472f, 2.0944f)
        for (ang in angles) {
            val dx = kotlin.math.cos(ang) * r
            val dy = kotlin.math.sin(ang) * r
            fun v(px: Float, py: Float, pz: Float, u: Float, vv: Float) {
                verts[o++] = px; verts[o++] = py; verts[o++] = pz
                verts[o++] = u; verts[o++] = vv
            }
            v(-dx, -dy, 0f, -1f, 0f)
            v( dx,  dy, 0f,  1f, 0f)
            v( dx,  dy, 1f,  1f, 1f)
            v(-dx, -dy, 0f, -1f, 0f)
            v( dx,  dy, 1f,  1f, 1f)
            v(-dx, -dy, 1f, -1f, 1f)
        }

        val vaos = IntArray(1); GLES30.glGenVertexArrays(1, vaos, 0); vao = vaos[0]
        val vbos = IntArray(1); GLES30.glGenBuffers(1, vbos, 0); vbo = vbos[0]
        val fb = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(verts).position(0)

        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, verts.size * 4, fb, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 20, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 20, 12)
        GLES30.glBindVertexArray(0)
    }

    fun reset() {
        prevGear = 1
        prevGas = false
        revPopCooldown = 0f
        overrunPopsLeft = 0
        overrunTimer = 0f
        activeFlashAge = 0f
        activeFlashDur = 0f
        throttleFlame = 0f
        flamePhase = 0f
        flameIntensity = 0f
    }

    private fun triggerPop(peak: Float, dur: Float, length: Float) {
        activeFlashAge = 0f
        activeFlashDur = dur
        activeFlashPeak = peak
        activeFlashLen = length
    }

    fun update(dt: Float, car: Car, gasPressed: Boolean, carWorldMatrix: FloatArray?) {
        val rpm = car.rpm
        val gear = car.gear

        if (revPopCooldown > 0f) revPopCooldown = max(0f, revPopCooldown - dt)

        // Короткие реалистичные отстрелы пламени ТОЛЬКО на переключениях передач, сбросе газа и отсечке (НЕ при обычном удержании газа!)
        if (gear != prevGear && gear > 0 && prevGear > 0 && rpm > 3900f) {
            triggerPop(
                peak = 0.88f + nextRand() * 0.16f,
                dur = 0.075f + nextRand() * 0.045f,
                length = 0.24f + nextRand() * 0.14f
            )
            overrunPopsLeft = 1
            overrunTimer = 0.085f
        }

        if (prevGas && !gasPressed && rpm > 4400f && !car.isReversing) {
            triggerPop(
                peak = 0.82f + nextRand() * 0.18f,
                dur = 0.070f + nextRand() * 0.045f,
                length = 0.22f + nextRand() * 0.13f
            )
            overrunPopsLeft = if (rpm > 5900f) 2 else 1
            overrunTimer = 0.095f + nextRand() * 0.065f
        }

        if (gasPressed && !car.isReversing && !car.isBraking && rpm > 6850f && revPopCooldown <= 0f) {
            triggerPop(
                peak = 0.76f + nextRand() * 0.20f,
                dur = 0.060f + nextRand() * 0.035f,
                length = 0.20f + nextRand() * 0.12f
            )
            revPopCooldown = 0.19f + nextRand() * 0.14f
        }

        if (overrunPopsLeft > 0) {
            overrunTimer -= dt
            if (overrunTimer <= 0f) {
                overrunPopsLeft--
                triggerPop(
                    peak = 0.62f + nextRand() * 0.20f,
                    dur = 0.060f + nextRand() * 0.035f,
                    length = 0.17f + nextRand() * 0.10f
                )
                overrunTimer = 0.095f + nextRand() * 0.070f
            }
        }

        prevGear = gear
        prevGas = gasPressed
        throttleFlame = 0f

        var popIntensity = 0f
        if (activeFlashDur > 0f && activeFlashAge < activeFlashDur) {
            activeFlashAge += dt
            val t = (activeFlashAge / activeFlashDur).coerceIn(0f, 1f)
            val env = min(1f, t * 9.0f) * (1f - t) * (1f - t)
            popIntensity = activeFlashPeak * env
        }
        flameIntensity = popIntensity

        if (carWorldMatrix != null) {
            val zOff = tipLocalZ - 0.35f
            worldTipX = carWorldMatrix[0] * tipLocalX + carWorldMatrix[4] * tipLocalY + carWorldMatrix[8] * zOff + carWorldMatrix[12]
            worldTipY = carWorldMatrix[1] * tipLocalX + carWorldMatrix[5] * tipLocalY + carWorldMatrix[9] * zOff + carWorldMatrix[13]
            worldTipZ = carWorldMatrix[2] * tipLocalX + carWorldMatrix[6] * tipLocalY + carWorldMatrix[10] * zOff + carWorldMatrix[14]
        }
    }

    fun draw(vp: FloatArray, carWorldMatrix: FloatArray, elapsed: Float, hdrOutput: Boolean) {
        if (flameIntensity < 0.02f) return

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        GLES30.glUseProgram(prog)
        GLES30.glUniformMatrix4fv(uVP, 1, false, vp, 0)
        GLES30.glUniformMatrix4fv(uCarModel, 1, false, carWorldMatrix, 0)
        val baseLen = activeFlashLen * (0.65f + 0.45f * flameIntensity)
        GLES30.glUniform1f(uIntensity, flameIntensity)
        GLES30.glUniform1f(uRadiusScale, flameRadiusScale)
        GLES30.glUniform1f(uHdr, if (hdrOutput) 1f else 0f)

        GLES30.glBindVertexArray(vao)
        val tips = tipLocalXs
        for (i in 0 until tips.size) {
            val lenScale = if (tips.size > 1) (0.94f + 0.08f * (i and 1)) else 1.0f
            GLES30.glUniform1f(uLength, baseLen * lenScale)
            GLES30.glUniform1f(uTime, elapsed + i * 0.37f)
            GLES30.glUniform3f(uTipLocal, tips[i], tipLocalY, tipLocalZ)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 18)
        }
        GLES30.glBindVertexArray(0)

        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /**
     * Рисует короткие синие отстрелы выхлопа для машины соперника в LAN по её CarSpec
     * (1 труба у Skyline R34 / Supra MK4, все 4 патрубка у Dodge Challenger).
     */
    fun drawForSpec(
        vp: FloatArray,
        carWorldMatrix: FloatArray,
        spec: CarSpec,
        intensity: Float,
        length: Float,
        elapsed: Float,
        hdrOutput: Boolean,
        phaseOffset: Float = 0f
    ) {
        if (intensity < 0.02f || prog == 0 || vao == 0) return

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        GLES30.glUseProgram(prog)
        GLES30.glUniformMatrix4fv(uVP, 1, false, vp, 0)
        GLES30.glUniformMatrix4fv(uCarModel, 1, false, carWorldMatrix, 0)
        val baseLen = length * (0.65f + 0.45f * intensity)
        GLES30.glUniform1f(uIntensity, intensity)
        GLES30.glUniform1f(uRadiusScale, spec.exhaustFlameRadiusScale)
        GLES30.glUniform1f(uHdr, if (hdrOutput) 1f else 0f)

        GLES30.glBindVertexArray(vao)
        val tips = spec.exhaustTipXs
        for (i in 0 until tips.size) {
            val lenScale = if (tips.size > 1) (0.94f + 0.08f * (i and 1)) else 1.0f
            GLES30.glUniform1f(uLength, baseLen * lenScale)
            GLES30.glUniform1f(uTime, elapsed + phaseOffset + i * 0.37f)
            GLES30.glUniform3f(uTipLocal, tips[i], spec.exhaustTipY, spec.exhaustTipZ)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 18)
        }
        GLES30.glBindVertexArray(0)

        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }
}

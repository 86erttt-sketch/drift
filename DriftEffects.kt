package com.example.shutoku

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Визуальные эффекты дрифта без вмешательства в физику:
 * - Объёмный дым из-под колёс (строго по реальному slipAngle / slipRatio в VehiclePhysics)
 * - Устойчивые следы шин на асфальте (до 1000 сегментов на ULTRA)
 * - Высокоскоростная дорожная взвесь и контактная тень под Silvia S15
 */
class DriftEffects {
    companion object {
        private const val MAX_PARTICLES = 320
        private const val PARTICLE_VERTS = MAX_PARTICLES * 6
        private const val PARTICLE_FLOATS_PER_VERT = 9

        private const val MAX_SKID_QUADS = 1000
        private const val SKID_VERTS = MAX_SKID_QUADS * 6
        private const val SKID_FLOATS_PER_VERT = 7
    }

    private var smokeProg = 0
    private var uSmokeVP = 0
    private var uSmokeTex = 0
    private var uSmokeTailPos = 0
    private var uSmokeBrake = 0
    private var uSmokeHdr = 0

    private var skidProg = 0
    private var uSkidVP = 0
    private var uSkidHdr = 0

    private var shadowProg = 0
    private var uShadowVP = 0
    private var uShadowTex = 0
    private var uShadowPos = 0
    private var uShadowYaw = 0

    private var smokeVao = 0
    private var smokeVbo = 0
    private val smokeData = FloatArray(PARTICLE_VERTS * PARTICLE_FLOATS_PER_VERT)
    private val smokeBuf: FloatBuffer = ByteBuffer
        .allocateDirect(smokeData.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private val pActive = BooleanArray(MAX_PARTICLES)
    private val pX = FloatArray(MAX_PARTICLES)
    private val pY = FloatArray(MAX_PARTICLES)
    private val pZ = FloatArray(MAX_PARTICLES)
    private val pVx = FloatArray(MAX_PARTICLES)
    private val pVy = FloatArray(MAX_PARTICLES)
    private val pVz = FloatArray(MAX_PARTICLES)
    private val pAge = FloatArray(MAX_PARTICLES)
    private val pLife = FloatArray(MAX_PARTICLES)
    private val pSize0 = FloatArray(MAX_PARTICLES)
    private val pSize1 = FloatArray(MAX_PARTICLES)
    private val pAlpha = FloatArray(MAX_PARTICLES)
    private val pTint = FloatArray(MAX_PARTICLES)
    private var pCursor = 0
    private val spawnAccum = FloatArray(4)
    private var rngState = 123456789

    private var skidVao = 0
    private var skidVbo = 0
    private val skidData = FloatArray(SKID_VERTS * SKID_FLOATS_PER_VERT)
    private val skidBuf: FloatBuffer = ByteBuffer
        .allocateDirect(skidData.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private var skidHead = 0
    private var skidCount = 0
    private val prevWheelValid = BooleanArray(4)
    private val prevWheelX = FloatArray(4)
    private val prevWheelZ = FloatArray(4)

    private var shadowVao = 0
    private var shadowVbo = 0

    private val smokeVS = """#version 300 es
uniform mat4 uVP;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aUv;
layout(location = 2) in vec4 aCol;
out vec2 vUv;
out vec4 vCol;
out vec3 vWorld;
void main() {
    vUv = aUv;
    vCol = aCol;
    vWorld = aPos;
    gl_Position = uVP * vec4(aPos, 1.0);
}
"""

    private val smokeFS = """#version 300 es
precision mediump float;
in vec2 vUv;
in vec4 vCol;
in vec3 vWorld;
uniform sampler2D uTex;
uniform vec3 uTailPos;
uniform float uBrake;
uniform float uHdr;
out vec4 outColor;
void main() {
    vec4 spr = texture(uTex, vUv);
    float a = spr.a * vCol.a;
    if (a < 0.004) discard;
    vec3 toT = uTailPos - vWorld;
    float d2 = dot(toT, toT);
    float tailGlow = 1.0 / (1.0 + d2 * 0.24);
    vec3 col = vCol.rgb * spr.rgb;
    col += vec3(0.95, 0.06, 0.03) * tailGlow * mix(0.42, 1.10, uBrake);
    if (uHdr < 0.5) {
        col = col / (col + vec3(0.8));
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    outColor = vec4(col, a);
}
"""

    private val skidVS = """#version 300 es
uniform mat4 uVP;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec4 aCol;
out vec4 vCol;
void main() {
    vCol = aCol;
    gl_Position = uVP * vec4(aPos, 1.0);
}
"""

    private val skidFS = """#version 300 es
precision mediump float;
in vec4 vCol;
uniform float uHdr;
out vec4 outColor;
void main() {
    vec3 c = vCol.rgb;
    if (uHdr < 0.5) {
        c = pow(max(c, vec3(0.0)), vec3(1.0 / 2.2));
    }
    outColor = vec4(c, vCol.a);
}
"""

    private val shadowVS = """#version 300 es
uniform mat4 uVP;
uniform vec3 uPos;
uniform float uYaw;
layout(location = 0) in vec2 aLocal;
layout(location = 1) in vec2 aUv;
out vec2 vUv;
void main() {
    float s = sin(uYaw);
    float c = cos(uYaw);
    vec3 w = vec3(
        uPos.x + aLocal.x * c + aLocal.y * s,
        0.024,
        uPos.z - aLocal.x * s + aLocal.y * c
    );
    vUv = aUv;
    gl_Position = uVP * vec4(w, 1.0);
}
"""

    private val shadowFS = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTex;
out vec4 outColor;
void main() {
    float a = texture(uTex, vUv).a;
    if (a < 0.01) discard;
    outColor = vec4(0.0, 0.0, 0.0, a * 0.80);
}
"""

    private fun nextRand(): Float {
        var x = rngState
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        rngState = x
        return ((x and 0x7FFFFFFF) / 2147483647f)
    }

    fun init(linkProgram: (String, String) -> Int) {
        smokeProg = linkProgram(smokeVS, smokeFS)
        uSmokeVP = GLES30.glGetUniformLocation(smokeProg, "uVP")
        uSmokeTex = GLES30.glGetUniformLocation(smokeProg, "uTex")
        uSmokeTailPos = GLES30.glGetUniformLocation(smokeProg, "uTailPos")
        uSmokeBrake = GLES30.glGetUniformLocation(smokeProg, "uBrake")
        uSmokeHdr = GLES30.glGetUniformLocation(smokeProg, "uHdr")

        skidProg = linkProgram(skidVS, skidFS)
        uSkidVP = GLES30.glGetUniformLocation(skidProg, "uVP")
        uSkidHdr = GLES30.glGetUniformLocation(skidProg, "uHdr")

        shadowProg = linkProgram(shadowVS, shadowFS)
        uShadowVP = GLES30.glGetUniformLocation(shadowProg, "uVP")
        uShadowTex = GLES30.glGetUniformLocation(shadowProg, "uTex")
        uShadowPos = GLES30.glGetUniformLocation(shadowProg, "uPos")
        uShadowYaw = GLES30.glGetUniformLocation(shadowProg, "uYaw")

        val vaos = IntArray(3)
        GLES30.glGenVertexArrays(3, vaos, 0)
        smokeVao = vaos[0]; skidVao = vaos[1]; shadowVao = vaos[2]

        val vbos = IntArray(3)
        GLES30.glGenBuffers(3, vbos, 0)
        smokeVbo = vbos[0]; skidVbo = vbos[1]; shadowVbo = vbos[2]

        GLES30.glBindVertexArray(smokeVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, smokeVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, smokeData.size * 4, null, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 36, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 36, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, 36, 20)

        GLES30.glBindVertexArray(skidVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skidVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, skidData.size * 4, null, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 28, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, 28, 12)

        val hw = 1.16f
        val hl = 2.42f
        val shVerts = floatArrayOf(
            -hw, -hl, 0f, 0f,
             hw, -hl, 1f, 0f,
             hw,  hl, 1f, 1f,
            -hw, -hl, 0f, 0f,
             hw,  hl, 1f, 1f,
            -hw,  hl, 0f, 1f
        )
        val shBuf = ByteBuffer.allocateDirect(shVerts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        shBuf.put(shVerts).position(0)
        GLES30.glBindVertexArray(shadowVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, shadowVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, shVerts.size * 4, shBuf, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8)
        GLES30.glBindVertexArray(0)
    }

    fun reset() {
        for (i in 0 until MAX_PARTICLES) pActive[i] = false
        for (i in 0 until 4) {
            prevWheelValid[i] = false
            spawnAccum[i] = 0f
        }
        skidHead = 0
        skidCount = 0
    }

    fun update(dt: Float, physics: VehiclePhysics, quality: QualityLevel) {
        val fx = sin(physics.yaw)
        val fz = cos(physics.yaw)
        val lx = fz
        val lz = -fx
        val speed = physics.speed

        for (i in 0 until MAX_PARTICLES) {
            if (!pActive[i]) continue
            pAge[i] += dt
            if (pAge[i] >= pLife[i]) {
                pActive[i] = false
                continue
            }
            val drag = max(0f, 1f - dt * 1.85f)
            pVx[i] *= drag
            pVz[i] *= drag
            pVy[i] += dt * (if (pTint[i] > 0.5f) 0.14f else 0.52f)
            pX[i] += pVx[i] * dt
            pY[i] += pVy[i] * dt
            pZ[i] += pVz[i] * dt
        }

        val allowParticles = quality.driftParticles
        val allowSkids = quality.skidMarks && quality.maxSkids > 0
        val capParticles = min(MAX_PARTICLES, quality.maxParticles)
        val capSkids = min(MAX_SKID_QUADS, quality.maxSkids)
        val ultraBoost = if (quality == QualityLevel.ULTRA) 1.35f else 1.0f

        for (i in 0 until 4) {
            val w = physics.wheels[i]
            val cfg = w.config
            val wx = physics.x + fx * cfg.mountZ + lx * cfg.mountX
            val wz = physics.z + fz * cfg.mountZ + lz * cfg.mountX

            val latSlip = max(0f, abs(w.slipAngle) - 0.145f)
            val longSlip = max(0f, abs(w.slipRatio) - 0.24f)
            val rawSlip = max(latSlip * 2.2f, longSlip * 1.45f)
            val slipIntensity = if (w.grounded && w.normalLoad > 120f && speed > 2.2f) {
                (rawSlip * min(1f, speed / 8.0f)).coerceIn(0f, 1f)
            } else 0f

            if (allowSkids && slipIntensity > 0.14f) {
                if (prevWheelValid[i]) {
                    val dx = wx - prevWheelX[i]
                    val dz = wz - prevWheelZ[i]
                    val dist = sqrt(dx * dx + dz * dz)
                    if (dist in 0.12f..3.5f) {
                        val alpha = (0.16f + slipIntensity * 0.46f).coerceIn(0.10f, 0.62f)
                        pushSkidQuad(prevWheelX[i], prevWheelZ[i], wx, wz, dx / dist, dz / dist, 0.12f, alpha, capSkids)
                        prevWheelX[i] = wx
                        prevWheelZ[i] = wz
                    } else if (dist > 3.5f) {
                        prevWheelX[i] = wx; prevWheelZ[i] = wz
                    }
                } else {
                    prevWheelValid[i] = true
                    prevWheelX[i] = wx
                    prevWheelZ[i] = wz
                }
            } else {
                prevWheelValid[i] = false
            }

            if (!allowParticles) continue

            val isRear = !cfg.isSteerable
            val smokeTrigger = if (isRear) 0.12f else 0.48f
            if (slipIntensity > smokeTrigger) {
                val rate = (if (isRear) 26f else 10f) * slipIntensity * ultraBoost
                spawnAccum[i] += dt * rate
                while (spawnAccum[i] >= 1f) {
                    spawnAccum[i] -= 1f
                    spawnParticle(
                        capParticles = capParticles,
                        x = wx + (nextRand() - 0.5f) * 0.18f,
                        y = 0.14f + nextRand() * 0.06f,
                        z = wz + (nextRand() - 0.5f) * 0.18f,
                        vx = physics.vx * 0.16f + (nextRand() - 0.5f) * 1.1f,
                        vy = 0.44f + nextRand() * 0.55f,
                        vz = physics.vz * 0.16f + (nextRand() - 0.5f) * 1.1f,
                        life = 0.80f + nextRand() * 0.70f,
                        size0 = 0.34f + slipIntensity * 0.22f,
                        size1 = 1.50f + slipIntensity * 1.45f,
                        alpha = (0.18f + slipIntensity * 0.36f).coerceIn(0.12f, 0.54f),
                        tint = 0f
                    )
                }
            } else if (isRear && w.grounded && speed > 28f && quality.tierIndex >= 2) {
                val sprayFactor = ((speed - 28f) / 28f).coerceIn(0f, 1f)
                spawnAccum[i] += dt * (8f * sprayFactor * ultraBoost)
                while (spawnAccum[i] >= 1f) {
                    spawnAccum[i] -= 1f
                    spawnParticle(
                        capParticles = capParticles,
                        x = wx + (nextRand() - 0.5f) * 0.22f,
                        y = 0.10f,
                        z = wz + (nextRand() - 0.5f) * 0.22f,
                        vx = physics.vx * 0.28f + (nextRand() - 0.5f) * 0.7f,
                        vy = 0.22f + nextRand() * 0.32f,
                        vz = physics.vz * 0.28f + (nextRand() - 0.5f) * 0.7f,
                        life = 0.30f + nextRand() * 0.22f,
                        size0 = 0.22f,
                        size1 = 0.82f,
                        alpha = 0.07f + sprayFactor * 0.08f,
                        tint = 1f
                    )
                }
            }
        }
    }

    private fun spawnParticle(
        capParticles: Int,
        x: Float, y: Float, z: Float,
        vx: Float, vy: Float, vz: Float,
        life: Float, size0: Float, size1: Float, alpha: Float, tint: Float
    ) {
        if (capParticles <= 0) return
        val idx = pCursor % capParticles
        pCursor = (pCursor + 1) % capParticles
        pActive[idx] = true
        pX[idx] = x; pY[idx] = y; pZ[idx] = z
        pVx[idx] = vx; pVy[idx] = vy; pVz[idx] = vz
        pAge[idx] = 0f
        pLife[idx] = life
        pSize0[idx] = size0
        pSize1[idx] = size1
        pAlpha[idx] = alpha
        pTint[idx] = tint
    }

    private fun pushSkidQuad(
        x0: Float, z0: Float, x1: Float, z1: Float,
        dx: Float, dz: Float, halfW: Float, alpha: Float, capSkids: Int
    ) {
        if (capSkids <= 0) return
        val px = -dz * halfW
        val pz = dx * halfW
        val y = 0.020f
        val slot = skidHead % capSkids
        val base = slot * 6 * SKID_FLOATS_PER_VERT
        val r = 0.018f; val g = 0.018f; val b = 0.020f

        var o = base
        fun v(vx: Float, vz: Float, a: Float) {
            skidData[o++] = vx; skidData[o++] = y; skidData[o++] = vz
            skidData[o++] = r; skidData[o++] = g; skidData[o++] = b; skidData[o++] = a
        }
        v(x0 - px, z0 - pz, alpha)
        v(x0 + px, z0 + pz, alpha)
        v(x1 + px, z1 + pz, alpha)
        v(x0 - px, z0 - pz, alpha)
        v(x1 + px, z1 + pz, alpha)
        v(x1 - px, z1 - pz, alpha)

        skidHead = (slot + 1) % capSkids
        if (skidCount < capSkids) skidCount++ else skidCount = capSkids
    }

    fun drawGroundOverlays(
        vp: FloatArray,
        carX: Float, carZ: Float, carYaw: Float,
        shadowTexId: Int,
        hdrOutput: Boolean,
        drawSkids: Boolean
    ) {
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        if (drawSkids && skidCount > 0) {
            val floatCount = skidCount * 6 * SKID_FLOATS_PER_VERT
            skidBuf.position(0)
            skidBuf.put(skidData, 0, floatCount)
            skidBuf.position(0)

            GLES30.glUseProgram(skidProg)
            GLES30.glUniformMatrix4fv(uSkidVP, 1, false, vp, 0)
            GLES30.glUniform1f(uSkidHdr, if (hdrOutput) 1f else 0f)
            GLES30.glBindVertexArray(skidVao)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skidVbo)
            GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, floatCount * 4, skidBuf)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, skidCount * 6)
        }

        GLES30.glUseProgram(shadowProg)
        GLES30.glUniformMatrix4fv(uShadowVP, 1, false, vp, 0)
        GLES30.glUniform3f(uShadowPos, carX, 0f, carZ)
        GLES30.glUniform1f(uShadowYaw, carYaw)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTexId)
        GLES30.glUniform1i(uShadowTex, 0)
        GLES30.glBindVertexArray(shadowVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 6)

        GLES30.glBindVertexArray(0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    fun drawSmoke(
        vp: FloatArray,
        camRightX: Float, camRightY: Float, camRightZ: Float,
        camUpX: Float, camUpY: Float, camUpZ: Float,
        tailX: Float, tailY: Float, tailZ: Float,
        braking: Boolean,
        smokeTexId: Int,
        hdrOutput: Boolean
    ) {
        var o = 0
        var activeQuads = 0
        for (i in 0 until MAX_PARTICLES) {
            if (!pActive[i]) continue
            val t = (pAge[i] / pLife[i]).coerceIn(0f, 1f)
            val fadeIn = min(1f, t * 5f)
            val fadeOut = (1f - t) * (1f - t)
            val alpha = pAlpha[i] * fadeIn * fadeOut
            if (alpha < 0.006f) continue

            val halfSz = (pSize0[i] + (pSize1[i] - pSize0[i]) * sqrt(t)) * 0.5f
            val rx = camRightX * halfSz; val ry = camRightY * halfSz; val rz = camRightZ * halfSz
            val ux = camUpX * halfSz; val uy = camUpY * halfSz; val uz = camUpZ * halfSz
            val cx = pX[i]; val cy = pY[i]; val cz = pZ[i]

            val isSpray = pTint[i] > 0.5f
            val cr = if (isSpray) 0.16f else 0.30f
            val cg = if (isSpray) 0.18f else 0.32f
            val cb = if (isSpray) 0.22f else 0.38f

            fun v(px: Float, py: Float, pz: Float, u: Float, vv: Float) {
                smokeData[o++] = px; smokeData[o++] = py; smokeData[o++] = pz
                smokeData[o++] = u; smokeData[o++] = vv
                smokeData[o++] = cr; smokeData[o++] = cg; smokeData[o++] = cb; smokeData[o++] = alpha
            }

            val x0 = cx - rx - ux; val y0 = cy - ry - uy; val z0 = cz - rz - uz
            val x1 = cx + rx - ux; val y1 = cy + ry - uy; val z1 = cz + rz - uz
            val x2 = cx + rx + ux; val y2 = cy + ry + uy; val z2 = cz + rz + uz
            val x3 = cx - rx + ux; val y3 = cy - ry + uy; val z3 = cz - rz + uz

            v(x0, y0, z0, 0f, 1f)
            v(x1, y1, z1, 1f, 1f)
            v(x2, y2, z2, 1f, 0f)
            v(x0, y0, z0, 0f, 1f)
            v(x2, y2, z2, 1f, 0f)
            v(x3, y3, z3, 0f, 0f)
            activeQuads++
        }

        if (activeQuads == 0) return

        smokeBuf.position(0)
        smokeBuf.put(smokeData, 0, o)
        smokeBuf.position(0)

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        GLES30.glUseProgram(smokeProg)
        GLES30.glUniformMatrix4fv(uSmokeVP, 1, false, vp, 0)
        GLES30.glUniform3f(uSmokeTailPos, tailX, tailY, tailZ)
        GLES30.glUniform1f(uSmokeBrake, if (braking) 1f else 0f)
        GLES30.glUniform1f(uSmokeHdr, if (hdrOutput) 1f else 0f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, smokeTexId)
        GLES30.glUniform1i(uSmokeTex, 0)

        GLES30.glBindVertexArray(smokeVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, smokeVbo)
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, o * 4, smokeBuf)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, activeQuads * 6)

        GLES30.glBindVertexArray(0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }
}

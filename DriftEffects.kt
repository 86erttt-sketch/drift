package com.example.shutoku

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Улучшенные визуальные эффекты дрифта без вмешательства в физику:
 * - Объёмный вращающийся дым из-под колёс с реакцией на скорость/пробуксовку,
 *   красным отблеском от стопов и тёплой подсветкой от ближайшего фонаря
 * - Мягкие следы шин с поперечным сглаживанием краёв (без резких прямоугольников)
 *   и постепенным естественным исчезновением по времени
 * - Высокоскоростная взвесь и двухслойная контактная тень под Silvia S15
 */
class DriftEffects {
    companion object {
        private const val MAX_PARTICLES = 360
        private const val PARTICLE_VERTS = MAX_PARTICLES * 6
        private const val PARTICLE_FLOATS_PER_VERT = 9

        private const val MAX_SKID_QUADS = 1200
        private const val SKID_VERTS = MAX_SKID_QUADS * 6
        // pos(3) + acrossU(1) + spawnTime(1) + baseAlpha(1) = 6 float (24 байта)
        private const val SKID_FLOATS_PER_VERT = 6
    }

    private var smokeProg = 0
    private var uSmokeVP = 0
    private var uSmokeTex = 0
    private var uSmokeTailPos = 0
    private var uSmokeLampPos = 0
    private var uSmokeFlamePos = 0
    private var uSmokeFlameInt = 0
    private var uSmokeBrake = 0
    private var uSmokeHdr = 0

    private var skidProg = 0
    private var uSkidVP = 0
    private var uSkidTime = 0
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

    // SoA пул частиц (0 аллокаций в игровом цикле)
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
    private val pRot = FloatArray(MAX_PARTICLES)
    private val pRotVel = FloatArray(MAX_PARTICLES)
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
    private var simClock = 0f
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
uniform vec3 uLampPos;
uniform vec3 uFlamePos;
uniform float uFlameInt;
uniform float uBrake;
uniform float uHdr;
out vec4 outColor;
void main() {
    vec4 spr = texture(uTex, vUv);
    float a = spr.a * vCol.a;
    if (a < 0.003) discard;

    vec3 toT = uTailPos - vWorld;
    float d2T = dot(toT, toT);
    float tailGlow = 1.0 / (1.0 + d2T * 0.22);

    vec3 toL = uLampPos - vWorld;
    float d2L = dot(toL, toL);
    float lampGlow = 1.0 / (1.0 + d2L * 0.0085);

    vec3 col = vCol.rgb * spr.rgb * 0.42;
    col += vec3(0.32, 0.26, 0.19) * lampGlow * spr.rgb;
    col += vec3(0.92, 0.06, 0.03) * tailGlow * mix(0.38, 1.10, uBrake);

    if (uFlameInt > 0.02) {
        vec3 toF = uFlamePos - vWorld;
        float fGlow = 1.0 / (1.0 + dot(toF, toF) * 0.55);
        col += vec3(0.18, 0.55, 1.0) * fGlow * uFlameInt * 1.15;
    }

    if (uHdr < 0.5) {
        col = clamp((col * (2.51 * col + 0.03)) / (col * (2.43 * col + 0.59) + 0.14), 0.0, 1.0);
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    outColor = vec4(col, a);
}
"""

    private val skidVS = """#version 300 es
uniform mat4 uVP;
layout(location = 0) in vec3 aPos;
layout(location = 1) in float aAcrossU;
layout(location = 2) in float aSpawnTime;
layout(location = 3) in float aBaseAlpha;
out float vAcrossU;
out float vSpawnTime;
out float vBaseAlpha;
void main() {
    vAcrossU = aAcrossU;
    vSpawnTime = aSpawnTime;
    vBaseAlpha = aBaseAlpha;
    gl_Position = uVP * vec4(aPos, 1.0);
}
"""

    private val skidFS = """#version 300 es
precision mediump float;
in float vAcrossU;
in float vSpawnTime;
in float vBaseAlpha;
uniform float uTime;
uniform float uHdr;
out vec4 outColor;
void main() {
    // Постепенное исчезновение следов резины (10с полная яркость, затем плавное затухание за 18с)
    float age = max(0.0, uTime - vSpawnTime);
    float lifeFade = 1.0 - smoothstep(10.0, 28.0, age);
    if (lifeFade < 0.01) discard;

    // Мягкие перьевые края следа + лёгкий рисунок протектора (никаких резких чёрных прямоугольников!)
    float edgeSoft = sin(clamp(vAcrossU, 0.0, 1.0) * 3.14159);
    edgeSoft = pow(edgeSoft, 0.65);
    float treadRib = 0.84 + 0.16 * cos((vAcrossU - 0.5) * 18.85);
    float alpha = vBaseAlpha * lifeFade * edgeSoft * treadRib;
    if (alpha < 0.006) discard;

    vec3 c = vec3(0.016, 0.016, 0.018);
    if (uHdr < 0.5) {
        c = pow(c, vec3(1.0 / 2.2));
    }
    outColor = vec4(c, alpha);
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
        0.017,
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
    outColor = vec4(0.0, 0.0, 0.0, clamp(a * 0.95, 0.0, 0.96));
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
        uSmokeLampPos = GLES30.glGetUniformLocation(smokeProg, "uLampPos")
        uSmokeFlamePos = GLES30.glGetUniformLocation(smokeProg, "uFlamePos")
        uSmokeFlameInt = GLES30.glGetUniformLocation(smokeProg, "uFlameInt")
        uSmokeBrake = GLES30.glGetUniformLocation(smokeProg, "uBrake")
        uSmokeHdr = GLES30.glGetUniformLocation(smokeProg, "uHdr")

        skidProg = linkProgram(skidVS, skidFS)
        uSkidVP = GLES30.glGetUniformLocation(skidProg, "uVP")
        uSkidTime = GLES30.glGetUniformLocation(skidProg, "uTime")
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
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 1, GLES30.GL_FLOAT, false, 24, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 1, GLES30.GL_FLOAT, false, 24, 16)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, 24, 20)

        val hw = 1.18f
        val hl = 2.44f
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
        simClock = 0f
    }

    fun update(dt: Float, physics: VehiclePhysics, quality: QualityLevel) {
        simClock += dt
        val fx = sin(physics.yaw)
        val fz = cos(physics.yaw)
        val lx = fz
        val lz = -fx
        val speed = physics.speed

        // Обновляем частицы: затухание скорости в воздушном следе + плавное закручивание
        for (i in 0 until MAX_PARTICLES) {
            if (!pActive[i]) continue
            pAge[i] += dt
            if (pAge[i] >= pLife[i]) {
                pActive[i] = false
                continue
            }
            val drag = max(0f, 1f - dt * 2.1f)
            pVx[i] *= drag
            pVz[i] *= drag
            pVy[i] += dt * (if (pTint[i] > 0.5f) 0.12f else 0.48f)
            pX[i] += pVx[i] * dt
            pY[i] += pVy[i] * dt
            pZ[i] += pVz[i] * dt
            pRot[i] += pRotVel[i] * dt
        }

        val allowParticles = quality.driftParticles
        val allowSkids = quality.skidMarks && quality.maxSkids > 0
        val capParticles = min(MAX_PARTICLES, quality.maxParticles)
        val capSkids = min(MAX_SKID_QUADS, quality.maxSkids)
        val ultraBoost = if (quality == QualityLevel.ULTRA) 1.38f else 1.0f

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
                        val alpha = (0.18f + slipIntensity * 0.48f).coerceIn(0.12f, 0.66f)
                        pushSkidQuad(prevWheelX[i], prevWheelZ[i], wx, wz, dx / dist, dz / dist, 0.13f, alpha, capSkids)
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
            val brakeLockSlip = if (physics.isBraking && w.grounded && speed > 6.5f && w.slipRatio < -0.22f) {
                ((-w.slipRatio - 0.22f) * 1.40f * min(1f, speed / 14f)).coerceIn(0f, 1f)
            } else 0f

            // Дым дрифта идёт из-под задних колёс строго пропорционально фактическому скольжению
            if (isRear && slipIntensity > 0.12f) {
                val densityCurve = slipIntensity * slipIntensity * 0.62f + slipIntensity * 0.38f
                val rate = (6f + 22f * densityCurve) * ultraBoost
                spawnAccum[i] += dt * rate
                val wheelBackKick = (w.angularVelocity * cfg.radius - physics.forwardSpeed).coerceIn(-6f, 10f) * 0.26f
                val latKick = (-physics.lateralSpeed * 0.16f).coerceIn(-2.0f, 2.0f)
                while (spawnAccum[i] >= 1f) {
                    spawnAccum[i] -= 1f
                    val wispy = nextRand() < 0.42f
                    val pAlpha = if (wispy) {
                        (0.08f + densityCurve * 0.16f)
                    } else {
                        (0.14f + densityCurve * 0.28f).coerceIn(0.10f, 0.42f)
                    }
                    spawnParticle(
                        capParticles = capParticles,
                        x = wx + (nextRand() - 0.5f) * 0.18f,
                        y = 0.12f + nextRand() * 0.06f,
                        z = wz + (nextRand() - 0.5f) * 0.18f,
                        vx = physics.vx * 0.18f - fx * wheelBackKick + lx * latKick + (nextRand() - 0.5f) * 1.10f,
                        vy = (if (wispy) 0.40f else 0.26f) + nextRand() * 0.36f,
                        vz = physics.vz * 0.18f - fz * wheelBackKick + lz * latKick + (nextRand() - 0.5f) * 1.10f,
                        life = (if (wispy) 1.05f else 0.78f) + nextRand() * 0.62f,
                        size0 = (if (wispy) 0.28f else 0.22f) + densityCurve * 0.16f,
                        size1 = (if (wispy) 1.55f else 1.12f) + densityCurve * 1.15f,
                        alpha = pAlpha,
                        rot = nextRand() * (2f * PI.toFloat()),
                        rotVel = (nextRand() - 0.5f) * 2.2f,
                        tint = 0f
                    )
                }
            } else if (brakeLockSlip > 0.14f) {
                val rate = 15f * brakeLockSlip * ultraBoost
                spawnAccum[i] += dt * rate
                while (spawnAccum[i] >= 1f) {
                    spawnAccum[i] -= 1f
                    spawnParticle(
                        capParticles = capParticles,
                        x = wx + (nextRand() - 0.5f) * 0.18f,
                        y = 0.11f + nextRand() * 0.05f,
                        z = wz + (nextRand() - 0.5f) * 0.18f,
                        vx = physics.vx * 0.15f + (nextRand() - 0.5f) * 0.85f,
                        vy = 0.22f + nextRand() * 0.26f,
                        vz = physics.vz * 0.15f + (nextRand() - 0.5f) * 0.85f,
                        life = 0.55f + nextRand() * 0.45f,
                        size0 = 0.26f + brakeLockSlip * 0.16f,
                        size1 = 1.05f + brakeLockSlip * 0.85f,
                        alpha = (0.14f + brakeLockSlip * 0.24f).coerceIn(0.10f, 0.38f),
                        rot = nextRand() * (2f * PI.toFloat()),
                        rotVel = (nextRand() - 0.5f) * 1.6f,
                        tint = 0.35f
                    )
                }
            } else if (isRear && w.grounded && speed > 28f && quality.tierIndex >= 2) {
                val sprayFactor = ((speed - 28f) / 28f).coerceIn(0f, 1f)
                spawnAccum[i] += dt * (8.5f * sprayFactor * ultraBoost)
                while (spawnAccum[i] >= 1f) {
                    spawnAccum[i] -= 1f
                    spawnParticle(
                        capParticles = capParticles,
                        x = wx + (nextRand() - 0.5f) * 0.24f,
                        y = 0.10f,
                        z = wz + (nextRand() - 0.5f) * 0.24f,
                        vx = physics.vx * 0.30f + (nextRand() - 0.5f) * 0.7f,
                        vy = 0.20f + nextRand() * 0.30f,
                        vz = physics.vz * 0.30f + (nextRand() - 0.5f) * 0.7f,
                        life = 0.32f + nextRand() * 0.24f,
                        size0 = 0.24f,
                        size1 = 0.88f,
                        alpha = 0.065f + sprayFactor * 0.085f,
                        rot = nextRand() * (2f * PI.toFloat()),
                        rotVel = (nextRand() - 0.5f) * 2.4f,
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
        life: Float, size0: Float, size1: Float, alpha: Float,
        rot: Float, rotVel: Float, tint: Float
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
        pRot[idx] = rot
        pRotVel[idx] = rotVel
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
        val tNow = simClock

        var o = base
        fun v(vx: Float, vz: Float, acrossU: Float) {
            skidData[o++] = vx; skidData[o++] = y; skidData[o++] = vz
            skidData[o++] = acrossU
            skidData[o++] = tNow
            skidData[o++] = alpha
        }
        v(x0 - px, z0 - pz, 0f)
        v(x0 + px, z0 + pz, 1f)
        v(x1 + px, z1 + pz, 1f)
        v(x0 - px, z0 - pz, 0f)
        v(x1 + px, z1 + pz, 1f)
        v(x1 - px, z1 - pz, 0f)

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
            GLES30.glUniform1f(uSkidTime, simClock)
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
        lampX: Float, lampY: Float, lampZ: Float,
        flameX: Float, flameY: Float, flameZ: Float,
        flameInt: Float,
        braking: Boolean,
        smokeTexId: Int,
        hdrOutput: Boolean
    ) {
        var o = 0
        var activeQuads = 0
        for (i in 0 until MAX_PARTICLES) {
            if (!pActive[i]) continue
            val t = (pAge[i] / pLife[i]).coerceIn(0f, 1f)
            val fadeIn = min(1f, t * 4.2f)
            val rem = 1f - t
            val fadeOut = rem * rem * (0.35f + 0.65f * rem)
            val alpha = pAlpha[i] * fadeIn * fadeOut
            if (alpha < 0.005f) continue

            val halfSz = (pSize0[i] + (pSize1[i] - pSize0[i]) * sqrt(t)) * 0.5f
            val ca = cos(pRot[i]) * halfSz
            val sa = sin(pRot[i]) * halfSz

            // Повёрнутый базис billboard-спрайта (никаких одинаковых штампованных облаков!)
            val rx = camRightX * ca + camUpX * sa
            val ry = camRightY * ca + camUpY * sa
            val rz = camRightZ * ca + camUpZ * sa

            val ux = -camRightX * sa + camUpX * ca
            val uy = -camRightY * sa + camUpY * ca
            val uz = -camRightZ * sa + camUpZ * ca

            val cx = pX[i]; val cy = pY[i]; val cz = pZ[i]

            val tintMode = pTint[i]
            val cr = when { tintMode > 0.6f -> 0.15f; tintMode > 0.2f -> 0.22f; else -> 0.31f }
            val cg = when { tintMode > 0.6f -> 0.17f; tintMode > 0.2f -> 0.24f; else -> 0.33f }
            val cb = when { tintMode > 0.6f -> 0.21f; tintMode > 0.2f -> 0.28f; else -> 0.38f }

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
        GLES30.glUniform3f(uSmokeLampPos, lampX, lampY, lampZ)
        GLES30.glUniform3f(uSmokeFlamePos, flameX, flameY, flameZ)
        GLES30.glUniform1f(uSmokeFlameInt, flameInt)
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

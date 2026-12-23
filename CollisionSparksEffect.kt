package com.example.shutoku

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Физическая система частиц искр при реальном ударе или трении кузова об ограждение:
 * - Появляется исключительно при подтверждённом контакте коллайдера кузова с отбойником (никогда от тормоза!)
 * - Точка появления — реальная точка контакта бампера/борта с бетонным ограждением
 * - Направление частиц рассчитывается по отражению скорости от нормали препятствия + разброс
 * - Интенсивность, скорость и количество частиц зависят от силы удара и скорости скольжения
 * - Частицы вытянуты вдоль вектора скорости (реальные штрихи искр), отскакивают от асфальта и быстро гаснут
 */
class CollisionSparksEffect {
    companion object {
        private const val MAX_SPARKS = 220
        private const val VERTS_PER_SPARK = 6
        private const val FLOATS_PER_VERT = 7 // pos(3) + uv(2) + heat(1) + alpha(1)
    }

    private var prog = 0
    private var uVP = 0
    private var uHdr = 0
    private var vao = 0
    private var vbo = 0

    private val vertData = FloatArray(MAX_SPARKS * VERTS_PER_SPARK * FLOATS_PER_VERT)
    private val vertBuf: FloatBuffer = ByteBuffer
        .allocateDirect(vertData.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private val active = BooleanArray(MAX_SPARKS)
    private val px = FloatArray(MAX_SPARKS)
    private val py = FloatArray(MAX_SPARKS)
    private val pz = FloatArray(MAX_SPARKS)
    private val vx = FloatArray(MAX_SPARKS)
    private val vy = FloatArray(MAX_SPARKS)
    private val vz = FloatArray(MAX_SPARKS)
    private val age = FloatArray(MAX_SPARKS)
    private val life = FloatArray(MAX_SPARKS)
    private val heat0 = FloatArray(MAX_SPARKS)
    private val roadHint = IntArray(MAX_SPARKS)
    private var cursor = 0
    private var spawnAccum = 0f
    private var rng = 42424242

    private val vs = """#version 300 es
uniform mat4 uVP;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aUv;
layout(location = 2) in float aHeat;
layout(location = 3) in float aAlpha;
out vec2 vUv;
out float vHeat;
out float vAlpha;
void main() {
    vUv = aUv;
    vHeat = aHeat;
    vAlpha = aAlpha;
    gl_Position = uVP * vec4(aPos, 1.0);
}
"""

    private val fs = """#version 300 es
precision highp float;
in vec2 vUv;
in float vHeat;
in float vAlpha;
uniform float uHdr;
out vec4 outColor;
void main() {
    float across = abs(vUv.x * 2.0 - 1.0);
    float along = clamp(vUv.y, 0.0, 1.0);
    // v=1 у горячей головки. К хвосту металл остывает и полоса сужается.
    float radius = 0.32 + 0.68 * along;
    float core = (1.0 - smoothstep(0.06, radius, across))
               * smoothstep(0.0, 0.74, along) * (1.0 - smoothstep(0.81, 1.0, along));
    if (core < 0.01) discard;
    float heat = vHeat * (0.50 + 0.50 * along);
    vec3 col = mix(vec3(0.92, 0.105, 0.012), vec3(1.0, 0.56, 0.095), smoothstep(0.17, 0.62, heat));
    float white = smoothstep(0.58, 0.90, heat) * (1.0 - smoothstep(0.04, 0.48, across));
    col = mix(col, vec3(1.0, 0.92, 0.73), white);
    float gain = (uHdr > 0.5 ? 3.65 : 1.64) * (0.52 + 0.48 * vHeat);
    outColor = vec4(col * gain, core * vAlpha);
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
        uHdr = GLES30.glGetUniformLocation(prog, "uHdr")

        val vaos = IntArray(1); GLES30.glGenVertexArrays(1, vaos, 0); vao = vaos[0]
        val vbos = IntArray(1); GLES30.glGenBuffers(1, vbos, 0); vbo = vbos[0]

        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertData.size * 4, null, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, FLOATS_PER_VERT * 4, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, FLOATS_PER_VERT * 4, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 1, GLES30.GL_FLOAT, false, FLOATS_PER_VERT * 4, 20)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, FLOATS_PER_VERT * 4, 24)
        GLES30.glBindVertexArray(0)
    }

    fun reset() {
        for (i in 0 until MAX_SPARKS) active[i] = false
        spawnAccum = 0f
    }

    fun update(dt: Float, physics: VehiclePhysics, track: Track, roadIndex: Int) {
        // 1. Интегрируем активные искры (гравитация, аэродинамическое торможение и отскок от дороги)
        for (i in 0 until MAX_SPARKS) {
            if (!active[i]) continue
            age[i] += dt
            if (age[i] >= life[i]) {
                active[i] = false
                continue
            }
            val drag = max(0f, 1f - dt * 2.4f)
            vx[i] *= drag
            vz[i] *= drag
            vy[i] -= 13.5f * dt
            px[i] += vx[i] * dt
            py[i] += vy[i] * dt
            pz[i] += vz[i] * dt
            val floor = if (track.hasElevation) track.surfaceHeightNear(px[i], pz[i], roadHint[i]) + 0.015f else 0.015f
            if (py[i] < floor) {
                py[i] = floor
                if (vy[i] < 0f) {
                    vy[i] = -vy[i] * (0.28f + nextRand() * 0.22f)
                    vx[i] *= 0.78f
                    vz[i] *= 0.78f
                }
            }
        }

        // 2. Спавн искр ТОЛЬКО при реальном контакте кузова с ограждением!
        val imp = physics.collisionImpulse
        if (imp > 0.85f) {
            val strength = ((imp - 0.85f) / 14.0f).coerceIn(0.15f, 1.0f)
            val nx = physics.collisionNormalX
            val nz = physics.collisionNormalZ
            // Касательный вектор вдоль стены
            val tx = -nz
            val tz = nx
            val vAlongWall = physics.vx * tx + physics.vz * tz

            val burstCount = (6 + (strength * 28f).toInt()).coerceIn(6, 34)
            spawnAccum += burstCount.toFloat()
            val toSpawn = spawnAccum.toInt()
            spawnAccum -= toSpawn

            for (k in 0 until toSpawn) {
                val slot = cursor
                cursor = (cursor + 1) % MAX_SPARKS
                active[slot] = true
                roadHint[slot] = roadIndex
                age[slot] = 0f
                life[slot] = 0.14f + nextRand() * (0.16f + strength * 0.14f)
                heat0[slot] = (0.72f + nextRand() * 0.28f) * (0.75f + 0.25f * strength)

                px[slot] = physics.collisionContactX + (nextRand() - 0.5f) * 0.16f
                py[slot] = physics.collisionContactY + (nextRand() - 0.5f) * 0.16f
                pz[slot] = physics.collisionContactZ + (nextRand() - 0.5f) * 0.16f

                val bounceSpeed = (2.2f + nextRand() * (4.5f + strength * 6.5f))
                val tangentVel = vAlongWall * (0.45f + nextRand() * 0.45f) + (nextRand() - 0.5f) * 3.8f
                vx[slot] = nx * bounceSpeed + tx * tangentVel
                vz[slot] = nz * bounceSpeed + tz * tangentVel
                vy[slot] = 1.1f + nextRand() * (3.2f + strength * 3.4f)
            }
        }

        // Сбрасываем однокадровый импульс после обработки
        physics.collisionImpulse = 0f
        physics.collisionScrape = 0f
    }

    private fun sparkVertex(offset: Int, x: Float, y: Float, z: Float, u: Float, v: Float, heat: Float, alpha: Float): Int {
        var o = offset
        vertData[o++] = x; vertData[o++] = y; vertData[o++] = z
        vertData[o++] = u; vertData[o++] = v
        vertData[o++] = heat; vertData[o++] = alpha
        return o
    }

    fun draw(vp: FloatArray, camX: Float, camY: Float, camZ: Float, hdrOutput: Boolean) {
        var o = 0
        var count = 0

        for (i in 0 until MAX_SPARKS) {
            if (!active[i]) continue
            val t = (age[i] / life[i]).coerceIn(0f, 1f)
            val rem = 1f - t
            val alpha = rem * rem
            if (alpha < 0.02f) continue
            val heat = heat0[i] * (1f - t * 0.72f)

            val cx = px[i]; val cy = py[i]; val cz = pz[i]
            val svx = vx[i]; val svy = vy[i]; val svz = vz[i]
            val spd = sqrt(svx * svx + svy * svy + svz * svz)
            val dirX: Float; val dirY: Float; val dirZ: Float
            if (spd > 0.05f) {
                dirX = svx / spd; dirY = svy / spd; dirZ = svz / spd
            } else {
                dirX = 0f; dirY = 1f; dirZ = 0f
            }

            // Вектор к камере для построения тонкого светового штриха вдоль траектории искры
            val toCamX = camX - cx; val toCamY = camY - cy; val toCamZ = camZ - cz
            var sideX = dirY * toCamZ - dirZ * toCamY
            var sideY = dirZ * toCamX - dirX * toCamZ
            var sideZ = dirX * toCamY - dirY * toCamX
            val sLen = sqrt(sideX * sideX + sideY * sideY + sideZ * sideZ)
            if (sLen > 1e-4f) {
                sideX /= sLen; sideY /= sLen; sideZ /= sLen
            } else {
                sideX = 1f; sideY = 0f; sideZ = 0f
            }

            val halfW = 0.022f + 0.016f * heat
            val streakLen = (0.14f + spd * 0.024f) * (0.45f + 0.55f * rem)

            val tx0 = cx - dirX * streakLen; val ty0 = cy - dirY * streakLen; val tz0 = cz - dirZ * streakLen
            val hx1 = cx + dirX * (streakLen * 0.35f); val hy1 = cy + dirY * (streakLen * 0.35f); val hz1 = cz + dirZ * (streakLen * 0.35f)

            val wx = sideX * halfW; val wy = sideY * halfW; val wz = sideZ * halfW

            o = sparkVertex(o, tx0 - wx, ty0 - wy, tz0 - wz, 0f, 0f, heat, alpha)
            o = sparkVertex(o, tx0 + wx, ty0 + wy, tz0 + wz, 1f, 0f, heat, alpha)
            o = sparkVertex(o, hx1 + wx, hy1 + wy, hz1 + wz, 1f, 1f, heat, alpha)
            o = sparkVertex(o, tx0 - wx, ty0 - wy, tz0 - wz, 0f, 0f, heat, alpha)
            o = sparkVertex(o, hx1 + wx, hy1 + wy, hz1 + wz, 1f, 1f, heat, alpha)
            o = sparkVertex(o, hx1 - wx, hy1 - wy, hz1 - wz, 0f, 1f, heat, alpha)
            count++
        }

        if (count == 0) return

        vertBuf.position(0)
        vertBuf.put(vertData, 0, o)
        vertBuf.position(0)

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        GLES30.glUseProgram(prog)
        GLES30.glUniformMatrix4fv(uVP, 1, false, vp, 0)
        GLES30.glUniform1f(uHdr, if (hdrOutput) 1f else 0f)

        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, o * 4, vertBuf)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, count * 6)
        GLES30.glBindVertexArray(0)

        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }
}

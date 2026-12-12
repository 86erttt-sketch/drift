package com.example.shutoku

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.util.Locale
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class GameRenderer : GLSurfaceView.Renderer {
    private val track = Track()
    private val car = Car(track)
    private val sound = SoundEngine()

    private lateinit var world: Mesh
    private lateinit var carMesh: Mesh
    private var prog = 0
    private var uVP = 0
    private var uModel = 0
    private var uCam = 0
    private var uCarPos = 0
    private var uCarDir = 0
    private var uTailPos = 0
    private var uBrake = 0
    private var uSky = 0
    private var uLamps = 0

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val model = FloatArray(16)
    private val lampBuf = FloatArray(12)
    private var aspect = 1.8f
    private var last = 0L
    private var camH = car.h

    private val sky = floatArrayOf(0.012f, 0.016f, 0.032f)

    @Volatile var hud: String = ""

    fun pauseSound() = sound.stop()
    fun resumeSound() = sound.start()

    private val vs = """#version 300 es
uniform mat4 uVP;
uniform mat4 uModel;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
layout(location = 2) in vec3 aCol;
layout(location = 3) in float aEmi;
layout(location = 4) in float aMat;
out vec3 vWorld;
out vec3 vNrm;
out vec3 vCol;
out float vEmi;
out float vMat;
void main() {
    vec4 w = uModel * vec4(aPos, 1.0);
    vWorld = w.xyz;
    vNrm = mat3(uModel) * aNrm;
    vCol = aCol;
    vEmi = aEmi;
    vMat = aMat;
    gl_Position = uVP * w;
}
"""

    private val fs = """#version 300 es
precision highp float;
in vec3 vWorld;
in vec3 vNrm;
in vec3 vCol;
in float vEmi;
in float vMat;

uniform vec3 uCam;
uniform vec3 uCarPos;
uniform vec3 uCarDir;
uniform vec3 uTailPos;
uniform float uBrake;
uniform vec3 uSky;
uniform vec3 uLamps[4];

out vec4 outColor;

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float noise2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

void main() {
    vec3 n = normalize(vNrm);
    vec3 viewDir = normalize(uCam - vWorld);
    vec3 baseCol = vCol;
    float emi = vEmi;
    vec3 emiCol = vCol;
    float specPow = 24.0;
    float specStr = 0.25;

    int mat = int(vMat + 0.5);

    if (mat == 0) {
        float g1 = noise2(vWorld.xz * 2.8);
        float g2 = noise2(vWorld.xz * 14.0);
        float puddles = smoothstep(0.45, 0.72, noise2(vWorld.xz * 0.14));
        baseCol *= (0.78 + 0.22 * g1 + 0.12 * g2);
        baseCol *= mix(1.0, 0.65, puddles);
        specStr = mix(0.25, 1.15, puddles);
        specPow = mix(20.0, 72.0, puddles);
    } else if (mat == 1) {
        float cNoise = noise2(vWorld.xz * 1.5 + vWorld.y * 2.0);
        float seam = smoothstep(0.02, 0.06, abs(fract((vWorld.x + vWorld.z) * 0.25) - 0.5));
        baseCol *= (0.75 + 0.25 * cNoise) * (0.7 + 0.3 * seam);
        specStr = 0.1;
    } else if (mat == 2) {
        if (abs(n.y) < 0.5) {
            float u = (abs(n.x) > 0.5) ? vWorld.z : vWorld.x;
            float v = vWorld.y;
            vec2 cell = floor(vec2(u * 0.38, v * 0.26));
            vec2 f = fract(vec2(u * 0.38, v * 0.26));
            float winMask = step(0.18, f.x) * step(f.x, 0.82) * step(0.22, f.y) * step(f.y, 0.78);
            float rnd = hash21(cell);
            if (winMask > 0.5 && v > 3.5 && rnd > 0.62) {
                emi = 0.85 * (0.6 + 0.4 * hash21(cell + 7.1));
                emiCol = (rnd > 0.82) ? vec3(1.0, 0.82, 0.52) : vec3(0.55, 0.8, 1.0);
            } else if (winMask > 0.5) {
                baseCol *= 0.45;
                specStr = 0.5;
            }
        }
    } else if (mat == 3) {
        float fres = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0);
        baseCol += vec3(0.06, 0.07, 0.14) * fres;
        specStr = 1.1;
        specPow = 64.0;
    } else if (mat == 4) {
        float fres = pow(1.0 - max(dot(n, viewDir), 0.0), 2.5);
        baseCol = mix(baseCol, vec3(0.12, 0.16, 0.26), fres * 0.7);
        specStr = 1.4;
        specPow = 96.0;
    }

    float hemi = 0.5 + 0.5 * n.y;
    vec3 amb = mix(vec3(0.035, 0.04, 0.065), vec3(0.07, 0.085, 0.14), hemi);
    vec3 moon = normalize(vec3(-0.3, 0.8, 0.4));
    float dif = max(dot(n, moon), 0.0) * 0.14;
    vec3 light = amb + vec3(0.6, 0.7, 1.0) * dif;
    vec3 specTotal = vec3(0.0);

    vec3 lampCol = vec3(1.0, 0.72, 0.36);
    for (int i = 0; i < 4; i++) {
        vec3 toL = uLamps[i] - vWorld;
        float d2 = dot(toL, toL);
        float att = 1.0 / (1.0 + d2 * 0.0085);
        vec3 lDir = toL * inversesqrt(max(d2, 0.01));
        float ndl = max(dot(n, lDir), 0.0);
        light += lampCol * ndl * att * 1.15;

        vec3 hDir = normalize(lDir + viewDir);
        float sp = pow(max(dot(n, hDir), 0.0), specPow);
        specTotal += lampCol * sp * att * specStr * 0.85;
    }

    vec3 toP = vWorld - uCarPos;
    float dist = length(toP);
    vec3 dir = toP / max(dist, 0.001);
    float cone = smoothstep(0.84, 0.96, dot(dir, uCarDir));
    float attH = clamp(1.0 - dist / 65.0, 0.0, 1.0);
    attH *= attH;
    float head = cone * attH * max(dot(n, -dir), 0.0) * 3.0;
    light += head * vec3(0.95, 0.96, 1.0);

    vec3 toT = uTailPos - vWorld;
    float dt2 = dot(toT, toT);
    float tailAtt = 1.0 / (1.0 + dt2 * 0.18);
    float tailBoost = mix(0.65, 1.6, uBrake);
    light += vec3(1.0, 0.06, 0.04) * max(dot(n, normalize(toT)), 0.0) * tailAtt * tailBoost;

    vec3 col = baseCol * light + specTotal + emiCol * emi * 1.35;

    float fogD = length(vWorld - uCam);
    float f = 1.0 - exp(-fogD * 0.0068);
    col = mix(col, uSky, clamp(f, 0.0, 1.0));

    col = col / (col + vec3(0.75));
    col = pow(col, vec3(1.0 / 2.2));
    outColor = vec4(col, 1.0);
}
"""

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("Shader error: " + GLES30.glGetShaderInfoLog(s))
        return s
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(
            sky[0].toDouble().pow(1 / 2.2).toFloat(),
            sky[1].toDouble().pow(1 / 2.2).toFloat(),
            sky[2].toDouble().pow(1 / 2.2).toFloat(), 1f
        )
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, compile(GLES30.GL_VERTEX_SHADER, vs))
        GLES30.glAttachShader(prog, compile(GLES30.GL_FRAGMENT_SHADER, fs))
        GLES30.glLinkProgram(prog)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("Link error: " + GLES30.glGetProgramInfoLog(prog))

        uVP = GLES30.glGetUniformLocation(prog, "uVP")
        uModel = GLES30.glGetUniformLocation(prog, "uModel")
        uCam = GLES30.glGetUniformLocation(prog, "uCam")
        uCarPos = GLES30.glGetUniformLocation(prog, "uCarPos")
        uCarDir = GLES30.glGetUniformLocation(prog, "uCarDir")
        uTailPos = GLES30.glGetUniformLocation(prog, "uTailPos")
        uBrake = GLES30.glGetUniformLocation(prog, "uBrake")
        uSky = GLES30.glGetUniformLocation(prog, "uSky")
        uLamps = GLES30.glGetUniformLocation(prog, "uLamps")

        world = Mesh(Scene.buildWorld(track))
        carMesh = Mesh(Scene.buildCar())
        sound.start()
        last = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        aspect = width.toFloat() / height.toFloat()
    }

    private fun fmt(t: Float): String {
        val m = (t / 60f).toInt()
        val s = t - m * 60f
        return String.format(Locale.US, "%d:%04.1f", m, s)
    }

    private fun updateNearestLamps() {
        val base = (car.nearestIdx / 12) * 12
        val offsets = intArrayOf(-12, 0, 12, 24)
        for (k in 0 until 4) {
            val idx = ((base + offsets[k]) % track.n + track.n) % track.n
            val side = if ((idx / 12) % 2 == 0) 1f else -1f
            lampBuf[k * 3] = track.cx[idx] + track.lx(idx) * side * (track.half - 0.8f)
            lampBuf[k * 3 + 1] = 6.8f
            lampBuf[k * 3 + 2] = track.cz[idx] + track.lz(idx) * side * (track.half - 0.8f)
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = min((now - last) / 1e9f, 0.05f)
        last = now

        if (Input.reset) { car.reset(); camH = car.h; Input.reset = false }
        var rem = dt
        while (rem > 0f) {
            val s = min(rem, 1f / 120f)
            car.update(s)
            rem -= s
        }

        sound.speed = car.speed
        sound.slip = car.slip
        sound.gas = Input.gas

        val dh = car.h - camH
        camH += atan2(sin(dh), cos(dh)) * min(1f, dt * 5f)
        val cfx = sin(camH)
        val cfz = cos(camH)
        val ex = car.x - cfx * 7.8f
        val ey = 2.8f
        val ez = car.z - cfz * 7.8f
        val fov = 60f + car.speed * 0.25f
        Matrix.perspectiveM(proj, 0, fov, aspect, 0.5f, 800f)
        Matrix.setLookAtM(view, 0, ex, ey, ez, car.x + cfx * 5f, 1.0f, car.z + cfz * 5f, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glUseProgram(prog)
        GLES30.glUniformMatrix4fv(uVP, 1, false, vp, 0)
        GLES30.glUniform3f(uCam, ex, ey, ez)
        GLES30.glUniform3f(uSky, sky[0], sky[1], sky[2])

        updateNearestLamps()
        GLES30.glUniform3fv(uLamps, 4, lampBuf, 0)

        val fx = sin(car.h)
        val fz = cos(car.h)
        GLES30.glUniform3f(uCarPos, car.x + fx * 2.3f, 0.72f, car.z + fz * 2.3f)
        GLES30.glUniform3f(uTailPos, car.x - fx * 2.4f, 0.65f, car.z - fz * 2.4f)
        GLES30.glUniform1f(uBrake, if (Input.brake) 1f else 0f)
        val dl = sqrt(fx * fx + 0.07f * 0.07f + fz * fz)
        GLES30.glUniform3f(uCarDir, fx / dl, -0.07f / dl, fz / dl)

        Matrix.setIdentityM(model, 0)
        GLES30.glUniformMatrix4fv(uModel, 1, false, model, 0)
        world.draw()

        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, car.x, 0f, car.z)
        Matrix.rotateM(model, 0, Math.toDegrees(car.h.toDouble()).toFloat(), 0f, 1f, 0f)
        GLES30.glUniformMatrix4fv(uModel, 1, false, model, 0)
        carMesh.draw()

        hud = String.format(
            Locale.US, "%3d km/h   КРУГ %d   %s   ЛУЧШИЙ %s",
            (car.speed * 3.6f).toInt(), car.lap, fmt(car.lapTime), if (car.best > 0f) fmt(car.best) else "--"
        )
    }
}

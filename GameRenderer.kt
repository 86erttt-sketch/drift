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

    private lateinit var world: Mesh
    private lateinit var carMesh: Mesh
    private var prog = 0
    private var uVP = 0
    private var uModel = 0
    private var uCam = 0
    private var uCarPos = 0
    private var uCarDir = 0
    private var uSky = 0

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val model = FloatArray(16)
    private var aspect = 1.8f
    private var last = 0L
    private var camH = car.h

    private val sky = floatArrayOf(0.015f, 0.02f, 0.05f)

    @Volatile var hud: String = ""

    private val vs = """#version 300 es
uniform mat4 uVP;
uniform mat4 uModel;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
layout(location = 2) in vec3 aCol;
layout(location = 3) in float aEmi;
out vec3 vWorld;
out vec3 vNrm;
out vec3 vCol;
out float vEmi;
void main() {
    vec4 w = uModel * vec4(aPos, 1.0);
    vWorld = w.xyz;
    vNrm = mat3(uModel) * aNrm;
    vCol = aCol;
    vEmi = aEmi;
    gl_Position = uVP * w;
}
"""

    private val fs = """#version 300 es
precision highp float;
in vec3 vWorld;
in vec3 vNrm;
in vec3 vCol;
in float vEmi;
uniform vec3 uCam;
uniform vec3 uCarPos;
uniform vec3 uCarDir;
uniform vec3 uSky;
out vec4 outColor;
void main() {
    vec3 n = normalize(vNrm);
    vec3 moon = normalize(vec3(-0.3, 0.8, 0.4));
    float hemi = 0.5 + 0.5 * n.y;
    vec3 amb = mix(vec3(0.08, 0.09, 0.14), vec3(0.14, 0.16, 0.26), hemi);
    float dif = max(dot(n, moon), 0.0) * 0.30;

    vec3 toP = vWorld - uCarPos;
    float dist = length(toP);
    vec3 dir = toP / max(dist, 0.001);
    float cone = smoothstep(0.86, 0.97, dot(dir, uCarDir));
    float att = clamp(1.0 - dist / 70.0, 0.0, 1.0);
    att *= att;
    float head = cone * att * max(dot(n, -dir), 0.0) * 3.5;

    vec3 col = vCol * (amb + dif + head * vec3(1.0, 0.95, 0.8)) + vCol * vEmi * 1.6;
    float f = 1.0 - exp(-length(vWorld - uCam) * 0.008);
    col = mix(col, uSky, f);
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
            sky[2].toDouble().pow(1 / 2.2).toFloat(), 1f)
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
        uSky = GLES30.glGetUniformLocation(prog, "uSky")

        world = Mesh(Scene.buildWorld(track))
        carMesh = Mesh(Scene.buildCar())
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

        // камера
        val dh = car.h - camH
        camH += atan2(sin(dh), cos(dh)) * min(1f, dt * 5f)
        val cfx = sin(camH)
        val cfz = cos(camH)
        val ex = car.x - cfx * 8f
        val ey = 3.0f
        val ez = car.z - cfz * 8f
        val fov = 60f + car.speed * 0.25f
        Matrix.perspectiveM(proj, 0, fov, aspect, 0.5f, 800f)
        Matrix.setLookAtM(view, 0, ex, ey, ez, car.x + cfx * 5f, 1.0f, car.z + cfz * 5f, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glUseProgram(prog)
        GLES30.glUniformMatrix4fv(uVP, 1, false, vp, 0)
        GLES30.glUniform3f(uCam, ex, ey, ez)
        GLES30.glUniform3f(uSky, sky[0], sky[1], sky[2])

        val fx = sin(car.h)
        val fz = cos(car.h)
        GLES30.glUniform3f(uCarPos, car.x + fx * 2.4f, 0.75f, car.z + fz * 2.4f)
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

        hud = String.format(Locale.US, "%3d km/h   КРУГ %d   %s   ЛУЧШИЙ %s",
            (car.speed * 3.6f).toInt(), car.lap, fmt(car.lapTime), if (car.best > 0f) fmt(car.best) else "--")
    }
}

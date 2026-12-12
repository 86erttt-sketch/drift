package com.example.shutoku

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class GameRenderer : GLSurfaceView.Renderer {
    private val track = Track()
    private val car = Car(track)
    private val sound = SoundEngine()

    private lateinit var world: Mesh
    private lateinit var carMesh: Mesh
    private var skyVao = 0

    // Шейдер мира и машины
    private var prog = 0
    private var uVP = 0
    private var uModel = 0
    private var uCam = 0
    private var uCarPos = 0
    private var uCarDir = 0
    private var uTailPos = 0
    private var uBrake = 0
    private var uTime = 0
    private var uLamps = 0

    // Шейдер процедурного ночного неба
    private var skyProg = 0
    private var uSkyFwd = 0
    private var uSkyRight = 0
    private var uSkyUp = 0
    private var uSkyTanFov = 0
    private var uSkyAspect = 0
    private var uSkyTime = 0

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val model = FloatArray(16)
    private val lampBuf = FloatArray(12)
    private var aspect = 1.8f
    private var last = 0L
    private var startNs = 0L
    private var camH = car.h

    @Volatile var hud: String = ""

    fun pauseSound() = sound.stop()
    fun resumeSound() = sound.start()

    // === ШЕЙДЕР НОЧНОГО НЕБА (ЛУНА, ЗВЕЗДЫ, ОБЛАКА, ГОРОДСКОЕ ЗАРЕВО) ===
    private val skyVS = """#version 300 es
layout(location = 0) in vec2 aPos;
out vec2 vNdc;
void main() {
    vNdc = aPos;
    gl_Position = vec4(aPos, 0.9999, 1.0);
}
"""

    private val skyFS = """#version 300 es
precision highp float;
in vec2 vNdc;
uniform vec3 uFwd;
uniform vec3 uRight;
uniform vec3 uUp;
uniform float uTanFov;
uniform float uAspect;
uniform float uTime;
out vec4 outColor;

float hash21(vec2 p) {
    p = fract(p * vec2(234.34, 435.345));
    p += dot(p, p + 34.23);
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

float fbm(vec2 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 4; i++) {
        v += a * noise2(p);
        p = p * 2.04 + vec2(13.1, 7.7);
        a *= 0.5;
    }
    return v;
}

void main() {
    vec3 dir = normalize(uFwd + uRight * (vNdc.x * uAspect * uTanFov) + uUp * (vNdc.y * uTanFov));
    float y = clamp(dir.y, 0.0, 1.0);

    // Глубокий градиент ночного токийского неба
    vec3 zenith = vec3(0.008, 0.014, 0.038);
    vec3 midSky = vec3(0.022, 0.032, 0.072);
    vec3 horizon = vec3(0.068, 0.052, 0.095);
    vec3 cityGlow = vec3(0.12, 0.075, 0.065);

    vec3 col = mix(horizon, midSky, pow(y, 0.45));
    col = mix(col, zenith, smoothstep(0.18, 0.85, y));
    // Мягкое теплое зарево мегаполиса прямо у горизонта
    col += cityGlow * exp(-y * 9.5) * 0.65;

    // Луна и мягкий ореол
    vec3 moonDir = normalize(vec3(-0.32, 0.36, 0.87));
    float mDot = max(dot(dir, moonDir), 0.0);
    float moonDisc = smoothstep(0.9986, 0.9993, mDot);
    float moonHalo = pow(mDot, 18.0) * 0.16 + pow(mDot, 140.0) * 0.35;
    col += vec3(0.72, 0.82, 1.0) * moonHalo + vec3(1.15, 1.18, 1.25) * moonDisc;

    // Звездное небо (выше линии засветки)
    if (y > 0.06) {
        vec2 starUv = dir.xz / (y + 0.35) * 85.0;
        vec2 sCell = floor(starUv);
        vec2 sFrac = fract(starUv) - 0.5;
        float rnd = hash21(sCell);
        if (rnd > 0.968) {
            float d = length(sFrac);
            float twinkle = 0.72 + 0.28 * sin(uTime * (2.0 + rnd * 4.0) + rnd * 50.0);
            float star = smoothstep(0.22, 0.0, d) * twinkle * smoothstep(0.06, 0.28, y);
            vec3 sCol = (rnd > 0.985) ? vec3(0.75, 0.88, 1.0) : vec3(1.0, 0.94, 0.82);
            col += sCol * star * 0.95;
        }
    }

    // Ночные облака с подсветкой от луны и города снизу
    if (y > 0.02) {
        vec2 cUv = dir.xz / (y + 0.16) * 0.65 + vec2(uTime * 0.008, uTime * 0.004);
        float cl = fbm(cUv * 2.2);
        float cloudMask = smoothstep(0.46, 0.78, cl) * smoothstep(0.02, 0.18, y);
        vec3 cloudCol = mix(vec3(0.045, 0.05, 0.085), vec3(0.14, 0.16, 0.24), pow(mDot, 4.0));
        cloudCol += vec3(0.09, 0.055, 0.05) * exp(-y * 4.5);
        col = mix(col, cloudCol, cloudMask * 0.62);
    }

    col = col / (col + vec3(0.8));
    col = pow(col, vec3(1.0 / 2.2));
    outColor = vec4(col, 1.0);
}
"""

    // === ОСНОВНОЙ ШЕЙДЕР МИРА, ТЕКСТУР ЗДАНИЙ И SILVIA S15 ===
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
uniform float uTime;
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
    float clearcoat = 0.0;

    int mat = int(vMat + 0.5);

    if (mat == 0) {
        // ДЕТАЛЬНЫЙ МОКРЫЙ АСФАЛЬТ
        float g1 = noise2(vWorld.xz * 2.5);
        float g2 = noise2(vWorld.xz * 16.0);
        float g3 = noise2(vWorld.xz * 48.0);
        float puddles = smoothstep(0.46, 0.72, noise2(vWorld.xz * 0.11));
        baseCol *= (0.76 + 0.18 * g1 + 0.10 * g2 + 0.06 * g3);
        baseCol *= mix(1.0, 0.62, puddles);
        specStr = mix(0.28, 1.35, puddles);
        specPow = mix(22.0, 88.0, puddles);
    } else if (mat == 1) {
        // БЕТОН, ОТБОЙНИКИ И ОПОРЫ
        float cNoise = noise2(vWorld.xz * 1.4 + vWorld.y * 2.2);
        float fine = noise2(vWorld.xz * 8.0 + vWorld.y * 9.0);
        float seam = smoothstep(0.015, 0.05, abs(fract((vWorld.x + vWorld.z) * 0.22) - 0.5));
        float grime = smoothstep(0.0, 0.45, vWorld.y);
        baseCol *= (0.72 + 0.22 * cNoise + 0.08 * fine) * (0.75 + 0.25 * seam) * (0.72 + 0.28 * grime);
        specStr = 0.12;
    } else if (mat == 2) {
        // СТЕКЛЯННЫЙ ОФИСНЫЙ НЕБОСКРЕБ (РАМЫ, ШТОРЫ, ОТРАЖЕНИЕ НЕБА, РАЗНЫЕ ОФИСЫ)
        if (abs(n.y) < 0.5) {
            float u = (abs(n.x) > 0.5) ? vWorld.z : vWorld.x;
            float v = vWorld.y;
            vec2 uv = vec2(u * 0.36, v * 0.27);
            vec2 cell = floor(uv);
            vec2 f = fract(uv);

            // алюминиевые переплеты (mullions)
            float frameX = smoothstep(0.05, 0.11, f.x) * smoothstep(0.95, 0.89, f.x);
            float frameY = smoothstep(0.08, 0.15, f.y) * smoothstep(0.92, 0.85, f.y);
            float glassMask = frameX * frameY;

            // группировка по этажам и офисам
            float floorId = cell.y;
            float officeId = floor(cell.x * 0.35);
            float officeOn = hash21(vec2(officeId * 1.7 + floor(u * 0.02), floorId * 2.3));
            float winRnd = hash21(cell + 19.3);

            // отражение ночного неба в темном стекле
            float fres = pow(1.0 - max(dot(n, viewDir), 0.0), 2.8);
            vec3 skyRefl = mix(vec3(0.03, 0.045, 0.09), vec3(0.11, 0.09, 0.15), fres);

            if (glassMask > 0.5 && v > 3.2) {
                float isLit = step(0.54, officeOn * 0.65 + winRnd * 0.35);
                if (isLit > 0.5) {
                    // эффект глубины комнаты и потолочной лампы + жалюзи
                    float blind = smoothstep(0.15, 0.88, f.y);
                    float roomGrad = mix(0.45, 1.0, blind) * (0.75 + 0.25 * noise2(vec2(u * 1.8, v * 1.8)));
                    emi = (0.55 + 0.55 * hash21(cell + 3.7)) * roomGrad;
                    if (officeOn > 0.78) {
                        emiCol = vec3(1.0, 0.82, 0.52); // теплый свет
                    } else if (officeOn > 0.42) {
                        emiCol = vec3(0.75, 0.88, 1.0); // офисный белый
                    } else {
                        emiCol = vec3(0.42, 0.85, 0.98); // неоновый циан
                    }
                } else {
                    baseCol = mix(baseCol * 0.4, skyRefl, 0.75);
                    specStr = 1.15;
                    specPow = 72.0;
                }
            } else {
                // металлический каркас фасада
                baseCol *= 0.55;
                specStr = 0.35;
            }
        }
    } else if (mat == 6) {
        // ЖИЛАЯ БЕТОННАЯ МНОГОЭТАЖКА (ПАНЕЛИ, БАЛКОНЫ, ТЕПЛЫЕ ОКНА)
        if (abs(n.y) < 0.5) {
            float u = (abs(n.x) > 0.5) ? vWorld.z : vWorld.x;
            float v = vWorld.y;
            vec2 uv = vec2(u * 0.28, v * 0.29);
            vec2 cell = floor(uv);
            vec2 f = fract(uv);

            float panelNoise = noise2(vec2(u * 0.6, v * 0.6));
            baseCol *= (0.82 + 0.24 * panelNoise);

            // бетонная плита балкона снизу каждого этажа
            float balcony = step(f.y, 0.24);
            float winMask = step(0.18, f.x) * step(f.x, 0.82) * step(0.28, f.y) * step(f.y, 0.84);
            float rnd = hash21(cell + 41.2);

            if (balcony > 0.5) {
                baseCol *= 0.62;
            } else if (winMask > 0.5 && v > 3.0) {
                if (rnd > 0.64) {
                    float curtain = 0.65 + 0.35 * sin(f.x * 18.0);
                    emi = (0.45 + 0.55 * hash21(cell + 9.4)) * curtain;
                    emiCol = (rnd > 0.82) ? vec3(1.0, 0.78, 0.42) : vec3(0.95, 0.9, 0.78);
                } else {
                    baseCol *= 0.25;
                    specStr = 0.65;
                    specPow = 48.0;
                }
            }
        }
    } else if (mat == 3) {
        // КУЗОВ SILVIA S15 (ПЕРЛАМУТР + ГЛЯНЦЕВЫЙ ЛАК)
        float ndv = max(dot(n, viewDir), 0.0);
        float fres = pow(1.0 - ndv, 3.2);
        // легкий сдвиг оттенка перламутра под углом
        vec3 pearl = mix(vec3(0.08, 0.14, 0.32), vec3(0.24, 0.08, 0.34), ndv);
        baseCol += pearl * fres * 0.85;
        specStr = 1.45;
        specPow = 84.0;
        clearcoat = 0.8;
    } else if (mat == 4) {
        // ТОНИРОВАННЫЕ СТЕКЛА АВТО
        float fres = pow(1.0 - max(dot(n, viewDir), 0.0), 2.4);
        baseCol = mix(baseCol, vec3(0.14, 0.19, 0.32), fres * 0.82);
        specStr = 1.75;
        specPow = 128.0;
        clearcoat = 1.0;
    } else if (mat == 7) {
        // МИГАЮЩИЙ КРАСНЫЙ МАЯЧОК НА НЕБОСКРЕБАХ
        float pulse = 0.35 + 0.65 * pow(0.5 + 0.5 * sin(uTime * 3.2 + vWorld.x * 0.1), 4.0);
        emi *= pulse;
    }

    // Приглушенный ночной эмбиент + лунный свет
    float hemi = 0.5 + 0.5 * n.y;
    vec3 amb = mix(vec3(0.032, 0.038, 0.062), vec3(0.075, 0.09, 0.155), hemi);
    vec3 moon = normalize(vec3(-0.32, 0.36, 0.87));
    float dif = max(dot(n, moon), 0.0) * 0.18;
    vec3 light = amb + vec3(0.65, 0.78, 1.0) * dif;
    vec3 specTotal = vec3(0.0);

    // Отражение неба на лаке машины
    if (clearcoat > 0.1) {
        vec3 refl = reflect(-viewDir, n);
        float ry = clamp(refl.y, 0.0, 1.0);
        vec3 envRefl = mix(vec3(0.08, 0.06, 0.10), vec3(0.02, 0.03, 0.07), pow(ry, 0.5));
        specTotal += envRefl * clearcoat * (0.25 + 0.75 * pow(1.0 - max(dot(n, viewDir), 0.0), 3.0));
    }

    // 4 ближайших фонаря шоссе
    vec3 lampCol = vec3(1.0, 0.74, 0.38);
    for (int i = 0; i < 4; i++) {
        vec3 toL = uLamps[i] - vWorld;
        float d2 = dot(toL, toL);
        float att = 1.0 / (1.0 + d2 * 0.0065);
        vec3 lDir = toL * inversesqrt(max(d2, 0.01));
        float ndl = max(dot(n, lDir), 0.0);
        light += lampCol * ndl * att * 1.1;

        vec3 hDir = normalize(lDir + viewDir);
        float sp = pow(max(dot(n, hDir), 0.0), specPow);
        specTotal += lampCol * sp * att * specStr * 0.9;
    }

    // Ксеноновые фары Silvia
    vec3 toP = vWorld - uCarPos;
    float dist = length(toP);
    vec3 dir = toP / max(dist, 0.001);
    float cone = smoothstep(0.82, 0.96, dot(dir, uCarDir));
    float attH = clamp(1.0 - dist / 75.0, 0.0, 1.0);
    attH *= attH;
    float head = cone * attH * max(dot(n, -dir), 0.0) * 3.2;
    light += head * vec3(0.92, 0.96, 1.0);

    // Красный отблеск от задних фонарей
    vec3 toT = uTailPos - vWorld;
    float dt2 = dot(toT, toT);
    float tailAtt = 1.0 / (1.0 + dt2 * 0.16);
    float tailBoost = mix(0.75, 1.8, uBrake);
    light += vec3(1.0, 0.05, 0.04) * max(dot(n, normalize(toT)), 0.0) * tailAtt * tailBoost;

    vec3 col = baseCol * light + specTotal + emiCol * emi * 1.35;

    // Туман, плавно сливающийся с горизонтом ночного неба
    vec3 horizonFog = vec3(0.068, 0.052, 0.095);
    float fogD = length(vWorld - uCam);
    float f = 1.0 - exp(-fogD * 0.0052);
    col = mix(col, horizonFog, clamp(f, 0.0, 1.0));

    col = col / (col + vec3(0.8));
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

    private fun linkProgram(vSrc: String, fSrc: String): Int {
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, compile(GLES30.GL_VERTEX_SHADER, vSrc))
        GLES30.glAttachShader(p, compile(GLES30.GL_FRAGMENT_SHADER, fSrc))
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("Link error: " + GLES30.glGetProgramInfoLog(p))
        return p
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.02f, 0.025f, 0.05f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        // Шейдер неба + полноэкранный треугольник
        skyProg = linkProgram(skyVS, skyFS)
        uSkyFwd = GLES30.glGetUniformLocation(skyProg, "uFwd")
        uSkyRight = GLES30.glGetUniformLocation(skyProg, "uRight")
        uSkyUp = GLES30.glGetUniformLocation(skyProg, "uUp")
        uSkyTanFov = GLES30.glGetUniformLocation(skyProg, "uTanFov")
        uSkyAspect = GLES30.glGetUniformLocation(skyProg, "uAspect")
        uSkyTime = GLES30.glGetUniformLocation(skyProg, "uTime")

        val skyIds = IntArray(1)
        GLES30.glGenVertexArrays(1, skyIds, 0)
        skyVao = skyIds[0]
        GLES30.glBindVertexArray(skyVao)
        val skyVb = IntArray(1)
        GLES30.glGenBuffers(1, skyVb, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skyVb[0])
        val tri = floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f)
        val fb = ByteBuffer.allocateDirect(tri.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(tri).position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, tri.size * 4, fb, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0)
        GLES30.glBindVertexArray(0)

        // Основной шейдер
        prog = linkProgram(vs, fs)
        uVP = GLES30.glGetUniformLocation(prog, "uVP")
        uModel = GLES30.glGetUniformLocation(prog, "uModel")
        uCam = GLES30.glGetUniformLocation(prog, "uCam")
        uCarPos = GLES30.glGetUniformLocation(prog, "uCarPos")
        uCarDir = GLES30.glGetUniformLocation(prog, "uCarDir")
        uTailPos = GLES30.glGetUniformLocation(prog, "uTailPos")
        uBrake = GLES30.glGetUniformLocation(prog, "uBrake")
        uTime = GLES30.glGetUniformLocation(prog, "uTime")
        uLamps = GLES30.glGetUniformLocation(prog, "uLamps")

        world = Mesh(Scene.buildWorld(track))
        carMesh = Mesh(Scene.buildCar())
        sound.start()
        startNs = System.nanoTime()
        last = startNs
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
            lampBuf[k * 3] = track.cx[idx] + track.lx(idx) * side * (track.half - 1.6f)
            lampBuf[k * 3 + 1] = 8.0f
            lampBuf[k * 3 + 2] = track.cz[idx] + track.lz(idx) * side * (track.half - 1.6f)
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = min((now - last) / 1e9f, 0.05f)
        val elapsed = (now - startNs) / 1e9f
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

        // Кинематографичная камера с легким запаздыванием в заносе
        val targetH = if (car.speed > 5f) {
            val velH = atan2(car.vx, car.vz)
            val diff = atan2(sin(velH - car.h), cos(velH - car.h))
            car.h + diff * 0.35f
        } else car.h
        val dh = targetH - camH
        camH += atan2(sin(dh), cos(dh)) * min(1f, dt * 5.2f)

        val cfx = sin(camH)
        val cfz = cos(camH)
        val ex = car.x - cfx * 6.9f
        val ey = 2.45f
        val ez = car.z - cfz * 6.9f
        val tx = car.x + cfx * 6.0f
        val ty = 1.05f
        val tz = car.z + cfz * 6.0f

        val fov = 60f + car.speed * 0.24f
        Matrix.perspectiveM(proj, 0, fov, aspect, 0.4f, 950f)
        Matrix.setLookAtM(view, 0, ex, ey, ez, tx, ty, tz, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        // 1. Рисуем процедурное ночное небо
        var fwdX = tx - ex; var fwdY = ty - ey; var fwdZ = tz - ez
        val fLen = sqrt(fwdX * fwdX + fwdY * fwdY + fwdZ * fwdZ)
        fwdX /= fLen; fwdY /= fLen; fwdZ /= fLen
        // right = normalize(cross(fwd, up(0,1,0))) = (-fwdZ, 0, fwdX)
        var rX = -fwdZ; var rZ = fwdX
        val rLen = sqrt(rX * rX + rZ * rZ)
        rX /= rLen; rZ /= rLen
        // up = cross(right, fwd)
        val uX = -rZ * fwdY
        val uY = rZ * fwdX - rX * fwdZ
        val uZ = rX * fwdY

        GLES30.glDepthMask(false)
        GLES30.glUseProgram(skyProg)
        GLES30.glUniform3f(uSkyFwd, fwdX, fwdY, fwdZ)
        GLES30.glUniform3f(uSkyRight, rX, 0f, rZ)
        GLES30.glUniform3f(uSkyUp, uX, uY, uZ)
        GLES30.glUniform1f(uSkyTanFov, tan(Math.toRadians(fov * 0.5)).toFloat())
        GLES30.glUniform1f(uSkyAspect, aspect)
        GLES30.glUniform1f(uSkyTime, elapsed)
        GLES30.glBindVertexArray(skyVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        GLES30.glDepthMask(true)

        // 2. Рисуем мир и Silvia S15
        GLES30.glUseProgram(prog)
        GLES30.glUniformMatrix4fv(uVP, 1, false, vp, 0)
        GLES30.glUniform3f(uCam, ex, ey, ez)
        GLES30.glUniform1f(uTime, elapsed)

        updateNearestLamps()
        GLES30.glUniform3fv(uLamps, 4, lampBuf, 0)

        val fx = sin(car.h)
        val fz = cos(car.h)
        GLES30.glUniform3f(uCarPos, car.x + fx * 2.25f, 0.62f, car.z + fz * 2.25f)
        GLES30.glUniform3f(uTailPos, car.x - fx * 2.35f, 0.65f, car.z - fz * 2.35f)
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

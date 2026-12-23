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
 * Реалистичные визуальные эффекты дрифта, торможения и следов шин (OpenGL ES 3.0, 0 аллокаций в игровом цикле):
 * - Объёмный дым из-под задних колёс: 2x2 атлас 4 разных клубов (8 силуэтов с зеркалированием) + вращение,
 *   сортировка back-to-front от камеры, затухание у асфальта без резких стыков, 3D-освещение от 2 ближайших
 *   уличных фонарей, обоих задних фонарей машины и выхлопного пламени
 * - Раздельная физическая реакция:
 *   * Спокойная езда = 0 дыма и 0 следов
 *   * Дрифт / пробуксовка задней оси = плавный прогрев шин и плотность дыма строго от интенсивности скольжения
 *   * Интенсивное торможение / блокировка = короткие плотные вспышки дыма без постоянного потока при лёгком торможении
 * - Непрерывные ленты следов шин (true connected ribbon per wheel):
 *   * Точная траектория каждого колеса с плавным появлением в начале и плавным затуханием в конце
 *   * Текстура протектора и зерна резины на асфальте, защита от Z-fighting через glPolygonOffset
 *   * Инкрементальная выгрузка только изменённых сегментов VBO (минимальная нагрузка на Android GPU)
 */
class DriftEffects {
    companion object {
        private const val MAX_PARTICLES = 380
        private const val PARTICLE_VERTS = MAX_PARTICLES * 6
        // pos(3) + uv(2) + rotation/tint/alpha(4) + localXY/height(3) = 12 float (48 байт)
        private const val PARTICLE_FLOATS_PER_VERT = 12

        private const val MAX_SKID_QUADS = 1280
        private const val SKID_VERTS = MAX_SKID_QUADS * 6
        // pos(3) + acrossU(1) + alongV(1) + spawnTime(1) + alpha(1) = 7 float (28 байт)
        private const val SKID_FLOATS_PER_VERT = 7
    }

    private var smokeProg = 0
    private var uSmokeVP = 0
    private var uSmokeTex = 0
    private var uSmokeCamRight = 0
    private var uSmokeCamUp = 0
    private var uSmokeCamPos = 0
    private var uSmokeTailL = 0
    private var uSmokeTailR = 0
    private var uSmokeLamp0Pos = 0
    private var uSmokeLamp0Col = 0
    private var uSmokeLamp1Pos = 0
    private var uSmokeLamp1Col = 0
    private var uSmokeFlamePos = 0
    private var uSmokeFlameInt = 0
    private var uSmokeBrake = 0
    private var uSmokeHdr = 0
    private var uSmokeScene = 0
    private var uSmokeDisplay = 0

    private var skidProg = 0
    private var uSkidVP = 0
    private var uSkidTime = 0
    private var uSkidHdr = 0

    private var shadowProg = 0
    private var uShadowVP = 0
    private var uShadowTex = 0
    private var uShadowRide = 0
    private var uShadowWheelF = 0
    private var uShadowWheelR = 0

    private var smokeVao = 0
    private var smokeVbo = 0
    private val smokeData = FloatArray(PARTICLE_VERTS * PARTICLE_FLOATS_PER_VERT)
    private val smokeBuf: FloatBuffer = ByteBuffer
        .allocateDirect(smokeData.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    // SoA пул частиц дыма (0 аллокаций в onDrawFrame)
    private val pActive = BooleanArray(MAX_PARTICLES)
    private val pX = FloatArray(MAX_PARTICLES)
    private val pY = FloatArray(MAX_PARTICLES)
    private val pFloor = FloatArray(MAX_PARTICLES)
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
    private val pTurbulencePhase = FloatArray(MAX_PARTICLES)
    private val pTurbulenceAmp = FloatArray(MAX_PARTICLES)
    private val pTint = FloatArray(MAX_PARTICLES) // 0.0 = дрифт-дым, 0.5 = тормозной дым
    private val pVariant = IntArray(MAX_PARTICLES) // 0..3 квадрант 2x2 атласа
    private val pFlip = BooleanArray(MAX_PARTICLES)
    private var pCursor = 0
    private var activeParticleCount = 0

    // Буферы сортировки частиц back-to-front (без аллокаций)
    private val sortIndices = IntArray(MAX_PARTICLES)
    private val sortDistSq = FloatArray(MAX_PARTICLES)

    private val spawnAccum = FloatArray(4)
    private val wheelDriftHeat = FloatArray(4)
    private val wheelBrakeHeat = FloatArray(4)
    private var prevForwardSpeed = 0f
    private var rngState = 123456789

    var localSmokeIntensity: Float = 0f
        private set

    // Буферы дыма и лент следов шин для удалённых машин в LAN (до 4 слотов x 2 задних колеса = 8 слотов, 0 аллокаций)
    private val remoteSpawnAccum = FloatArray(LocalMultiplayer.MAX_PLAYERS * 2)
    private val remoteSkidActive = BooleanArray(LocalMultiplayer.MAX_PLAYERS * 2)
    private val remoteSkidCenterX = FloatArray(LocalMultiplayer.MAX_PLAYERS * 2)
    private val remoteSkidCenterZ = FloatArray(LocalMultiplayer.MAX_PLAYERS * 2)
    private val remoteSkidLeftX = FloatArray(LocalMultiplayer.MAX_PLAYERS * 2)
    private val remoteSkidLeftZ = FloatArray(LocalMultiplayer.MAX_PLAYERS * 2)
    private val remoteSkidRightX = FloatArray(LocalMultiplayer.MAX_PLAYERS * 2)
    private val remoteSkidRightZ = FloatArray(LocalMultiplayer.MAX_PLAYERS * 2)
    private val remoteSkidY = FloatArray(LocalMultiplayer.MAX_PLAYERS * 2)
    private val remoteSkidAlpha = FloatArray(LocalMultiplayer.MAX_PLAYERS * 2)
    private val remoteSkidAlongV = FloatArray(LocalMultiplayer.MAX_PLAYERS * 2)
    private val remoteSkidTime = FloatArray(LocalMultiplayer.MAX_PLAYERS * 2)

    // Непрерывные ленты следов шин (SoA per wheel + кольцевой VBO с отслеживанием dirty-диапазона)
    private var skidVao = 0
    private var skidVbo = 0
    private val skidData = FloatArray(SKID_VERTS * SKID_FLOATS_PER_VERT)
    private val skidBuf: FloatBuffer = ByteBuffer
        .allocateDirect(skidData.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private var skidHead = 0
    private var skidCount = 0
    private var skidDirtyMin = Int.MAX_VALUE
    private var skidDirtyMax = -1
    private var simClock = 0f

    private val prevSkidActive = BooleanArray(4)
    private val prevSkidCenterX = FloatArray(4)
    private val prevSkidCenterZ = FloatArray(4)
    private val prevSkidLeftX = FloatArray(4)
    private val prevSkidLeftZ = FloatArray(4)
    private val prevSkidRightX = FloatArray(4)
    private val prevSkidRightZ = FloatArray(4)
    private val prevSkidY = FloatArray(4)
    private val prevSkidAlpha = FloatArray(4)
    private val prevSkidAlongV = FloatArray(4)
    private val prevSkidTime = FloatArray(4)

    private var shadowVao = 0
    private var shadowVbo = 0
    private var shadowIbo = 0
    private val shadowVertData = FloatArray(9 * 7) // 3x3 сетка: world(3) + uv(2) + localCar(2)
    private val shadowVertBuf: FloatBuffer = ByteBuffer
        .allocateDirect(9 * 7 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private val smokeVS = """#version 300 es
uniform mat4 uVP;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aUv;
layout(location = 2) in vec4 aPuff; // cos, sin, signed brightness (mirror), alpha
layout(location = 3) in vec3 aLocal;
out vec2 vUv;
flat out vec4 vPuff;
out vec3 vWorld;
out vec3 vLocal;
void main() {
    vUv = aUv;
    vPuff = aPuff;
    vWorld = aPos;
    vLocal = aLocal;
    gl_Position = uVP * vec4(aPos, 1.0);
}
"""

    private val smokeFS = """#version 300 es
precision highp float;
in vec2 vUv;
flat in vec4 vPuff;
in vec3 vWorld;
in vec3 vLocal;

uniform sampler2D uTex;
uniform vec3 uCamRight;
uniform vec3 uCamUp;
uniform vec3 uCamPos;
uniform vec3 uTailL;
uniform vec3 uTailR;
uniform vec3 uLamp0Pos;
uniform vec3 uLamp0Col;
uniform vec3 uLamp1Pos;
uniform vec3 uLamp1Col;
uniform vec3 uFlamePos;
uniform float uFlameInt;
uniform float uBrake;
uniform float uHdr;
uniform vec2 uSceneLight; // Touge, tunnel
uniform vec4 uDisplay; // exposure RGB, contrast
${NightShader.DISPLAY}

out vec4 outColor;

void main() {
    vec4 spr = texture(uTex, vUv);
    float groundFeather = smoothstep(-0.02, 0.23, vLocal.z);
    float a = spr.a * vPuff.w * groundFeather;
    if (a < 0.004) discard;

    // GLUtils загружает ARGB_8888 с RGB, умноженным на альфу.
    // Возвращаем нормали и плотность после фильтрации, поворачиваем вместе с атласом.
    vec3 field = clamp(spr.rgb / max(spr.a, 0.004), 0.0, 1.0);
    vec2 lobe = field.rg * 2.0 - 1.0;
    lobe.x *= sign(vPuff.z);
    vec2 lobeN = mat2(vPuff.xy, vec2(-vPuff.y, vPuff.x)) * lobe;
    vec3 toCam = normalize(uCamPos - vWorld);
    vec2 combinedXY = clamp(vLocal.xy * 0.58 + lobeN * 0.42, vec2(-0.92), vec2(0.92));
    float zDome = sqrt(max(0.08, 1.0 - dot(combinedXY, combinedXY)));
    vec3 puffN = normalize(uCamRight * combinedXY.x + uCamUp * combinedXY.y + toCam * zDome);

    float coreDensity = field.b;
    float hemi = clamp(puffN.y * 0.5 + 0.5, 0.0, 1.0);
    vec3 skylight = mix(vec3(0.205, 0.223, 0.264), vec3(0.178, 0.245, 0.327), uSceneLight.x);
    vec3 col = skylight * (0.54 + 0.60 * hemi) * abs(vPuff.z)
             * (1.0 - 0.56 * uSceneLight.y) * (0.73 + 0.27 * coreDensity);
    float rim = 1.0 - clamp(dot(puffN, toCam), 0.0, 1.0);
    rim *= rim;

    // 1. Направленное мягкое освещение от 2 ближайших уличных фонарей (wrap-lighting + подсветка краёв)
    vec3 toL0 = uLamp0Pos - vWorld;
    float d2L0 = dot(toL0, toL0);
    vec3 dirL0 = toL0 * inversesqrt(max(d2L0, 0.01));
    float attL0 = 1.0 / (1.0 + d2L0 * 0.0095);
    float wrapL0 = clamp((dot(puffN, dirL0) + 0.65) / 1.65, 0.0, 1.0);
    float rimL0 = rim * max(0.0, dot(-toCam, dirL0) * 0.5 + 0.5);
    col += uLamp0Col * attL0 * (0.42 * wrapL0 * coreDensity + 0.22 * rimL0);

    vec3 toL1 = uLamp1Pos - vWorld;
    float d2L1 = dot(toL1, toL1);
    vec3 dirL1 = toL1 * inversesqrt(max(d2L1, 0.01));
    float attL1 = 1.0 / (1.0 + d2L1 * 0.011);
    float wrapL1 = clamp((dot(puffN, dirL1) + 0.65) / 1.65, 0.0, 1.0);
    float rimL1 = rim * max(0.0, dot(-toCam, dirL1) * 0.5 + 0.5);
    col += uLamp1Col * attL1 * (0.34 * wrapL1 * coreDensity + 0.17 * rimL1);

    // 2. Красное объёмное просвечивание дыма от левого и правого задних фонарей машины (сильнее при торможении!)
    vec3 toTL = uTailL - vWorld;
    float d2TL = dot(toTL, toTL);
    vec3 dirTL = toTL * inversesqrt(max(d2TL, 0.01));
    float attTL = 1.0 / (1.0 + d2TL * 0.30);
    float wrapTL = clamp((dot(puffN, dirTL) + 0.85) / 1.85, 0.0, 1.0);

    vec3 toTR = uTailR - vWorld;
    float d2TR = dot(toTR, toTR);
    vec3 dirTR = toTR * inversesqrt(max(d2TR, 0.01));
    float attTR = 1.0 / (1.0 + d2TR * 0.30);
    float wrapTR = clamp((dot(puffN, dirTR) + 0.85) / 1.85, 0.0, 1.0);

    float tailPower = mix(0.26, 0.83, uBrake);
    col += vec3(0.95, 0.065, 0.030) * (attTL * wrapTL + attTR * wrapTR) * tailPower * (0.75 + 0.25 * coreDensity);

    // 3. Синий отблеск короткой вспышки выхлопа в ближайших клубах дыма
    if (uFlameInt > 0.02) {
        vec3 toF = uFlamePos - vWorld;
        float fAtt = 1.0 / (1.0 + dot(toF, toF) * 0.45);
        col += vec3(0.16, 0.56, 1.0) * fAtt * uFlameInt * 0.95;
    }

    if (uHdr < 0.5) col = nightDisplay(col, uDisplay.rgb, uDisplay.a);
    outColor = vec4(col, clamp(a, 0.0, 0.92));
}
"""

    private val skidVS = """#version 300 es
uniform mat4 uVP;
layout(location = 0) in vec3 aPos;
layout(location = 1) in float aAcrossU;
layout(location = 2) in float aAlongV;
layout(location = 3) in float aSpawnTime;
layout(location = 4) in float aAlpha;
out float vAcrossU;
out float vAlongV;
out float vSpawnTime;
out float vAlpha;
void main() {
    vAcrossU = aAcrossU;
    vAlongV = aAlongV;
    vSpawnTime = aSpawnTime;
    vAlpha = aAlpha;
    gl_Position = uVP * vec4(aPos, 1.0);
}
"""

    private val skidFS = """#version 300 es
precision highp float;
in float vAcrossU;
in float vAlongV;
in float vSpawnTime;
in float vAlpha;
uniform float uTime;
uniform float uHdr;
out vec4 outColor;
void main() {
    // Следы держатся на дороге 16с на полной насыщенности, затем мягко растворяются за 20с (итого 36с)
    float age = max(0.0, uTime - vSpawnTime);
    float lifeFade = 1.0 - smoothstep(16.0, 36.0, age);
    // Производные берём до discard. Под пикселем протектор переходит в среднее покрытие.
    float u = clamp(vAcrossU, 0.0, 1.0);
    float du = fwidth(vAcrossU);
    float dv = fwidth(vAlongV);
    float edgeSoft = smoothstep(0.0, 0.16 + min(du, 0.20), min(u, 1.0 - u));
    float tread = 1.0 - smoothstep(0.055, 0.17, du);
    float grooves = 0.77 + 0.21 * tread * cos((u - 0.5) * 25.1327);
    float grain = 0.83 + 0.14 * (1.0 - smoothstep(0.05, 0.18, dv)) * sin(vAlongV * 16.0 + u * 9.0);
    float alpha = vAlpha * lifeFade * edgeSoft * grooves * grain * (1.0 - smoothstep(0.55, 1.5, du));
    if (alpha < 0.008) discard;

    // Глубокий тёмно-угольный цвет горячей резины (чуть темнее мокрого ночного асфальта)
    vec3 c = vec3(0.0030, 0.0034, 0.0041);
    if (uHdr < 0.5) {
        c = pow(c, vec3(1.0 / 2.2));
    }
    outColor = vec4(c, clamp(alpha, 0.0, 0.82));
}
"""

    private val shadowVS = """#version 300 es
uniform mat4 uVP;
uniform float uRide;
layout(location = 0) in vec3 aWorld;
layout(location = 1) in vec2 aUv;
layout(location = 2) in vec2 aLocalCar;
out vec2 vUv;
out vec2 vLocalCar;
out float vRideAtt;
void main() {
    vUv = aUv;
    vLocalCar = aLocalCar;
    vRideAtt = clamp(1.0 - max(uRide, 0.0) * 1.4, 0.82, 1.04);
    gl_Position = uVP * vec4(aWorld, 1.0);
}
"""

    private val shadowFS = """#version 300 es
precision mediump float;
in vec2 vUv;
in vec2 vLocalCar;
in float vRideAtt;
uniform sampler2D uTex;
uniform vec2 uWheelF;
uniform vec2 uWheelR;
out vec4 outColor;
void main() {
    float texA = texture(uTex, vUv).a;

    // Точные мягкие пятна контакта 4 шин конкретной модели (Skyline R34 / Supra MK4) + AO порогов
    vec2 p = vLocalCar;
    vec2 df = max(abs(vec2(abs(p.x) - uWheelF.x, p.y - uWheelF.y)) - vec2(0.08, 0.14), vec2(0.0)) / vec2(0.16, 0.22);
    vec2 dr = max(abs(vec2(abs(p.x) - uWheelR.x, p.y - uWheelR.y)) - vec2(0.09, 0.15), vec2(0.0)) / vec2(0.17, 0.23);
    float tireF = exp(-dot(df, df) * 3.1) * 0.82;
    float tireR = exp(-dot(dr, dr) * 3.1) * 0.84;
    float tirePatch = max(tireF, tireR);

    // Плотная тень под порогами, широкими арками и диффузором между осями + чёткие пятна 4 шин
    float halfTrack = mix(uWheelR.x, uWheelF.x, clamp((p.y - uWheelR.y) / max(uWheelF.y - uWheelR.y, 0.5), 0.0, 1.0));
    float dxSill = max(abs(p.x) - (halfTrack + 0.02), 0.0) / 0.22;
    float dzBody = max(abs(p.y) - (uWheelF.y + 0.62), 0.0) / 0.38;
    float sillAo = exp(-(dxSill * dxSill + dzBody * dzBody) * 3.0) * 0.62;

    float combined = 1.0 - (1.0 - texA * 0.90) * (1.0 - tirePatch) * (1.0 - sillAo);
    float a = clamp(combined * vRideAtt, 0.0, 0.96);
    if (a < 0.008) discard;
    outColor = vec4(0.002, 0.003, 0.005, a);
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

    /**
     * Сброс OpenGL-дескрипторов после потери EGL-контекста (без вызовов glDelete*, CPU-буферы сохраняются).
     */
    fun resetGlHandles() {
        smokeProg = 0
        skidProg = 0
        shadowProg = 0
        smokeVao = 0
        smokeVbo = 0
        skidVao = 0
        skidVbo = 0
        shadowVao = 0
        shadowVbo = 0
        shadowIbo = 0
    }

    fun init(linkProgram: (String, String) -> Int) {
        resetGlHandles()
        smokeProg = linkProgram(smokeVS, smokeFS)
        uSmokeVP = GLES30.glGetUniformLocation(smokeProg, "uVP")
        uSmokeTex = GLES30.glGetUniformLocation(smokeProg, "uTex")
        uSmokeCamRight = GLES30.glGetUniformLocation(smokeProg, "uCamRight")
        uSmokeCamUp = GLES30.glGetUniformLocation(smokeProg, "uCamUp")
        uSmokeCamPos = GLES30.glGetUniformLocation(smokeProg, "uCamPos")
        uSmokeTailL = GLES30.glGetUniformLocation(smokeProg, "uTailL")
        uSmokeTailR = GLES30.glGetUniformLocation(smokeProg, "uTailR")
        uSmokeLamp0Pos = GLES30.glGetUniformLocation(smokeProg, "uLamp0Pos")
        uSmokeLamp0Col = GLES30.glGetUniformLocation(smokeProg, "uLamp0Col")
        uSmokeLamp1Pos = GLES30.glGetUniformLocation(smokeProg, "uLamp1Pos")
        uSmokeLamp1Col = GLES30.glGetUniformLocation(smokeProg, "uLamp1Col")
        uSmokeFlamePos = GLES30.glGetUniformLocation(smokeProg, "uFlamePos")
        uSmokeFlameInt = GLES30.glGetUniformLocation(smokeProg, "uFlameInt")
        uSmokeBrake = GLES30.glGetUniformLocation(smokeProg, "uBrake")
        uSmokeHdr = GLES30.glGetUniformLocation(smokeProg, "uHdr")
        uSmokeScene = GLES30.glGetUniformLocation(smokeProg, "uSceneLight")
        uSmokeDisplay = GLES30.glGetUniformLocation(smokeProg, "uDisplay")

        skidProg = linkProgram(skidVS, skidFS)
        uSkidVP = GLES30.glGetUniformLocation(skidProg, "uVP")
        uSkidTime = GLES30.glGetUniformLocation(skidProg, "uTime")
        uSkidHdr = GLES30.glGetUniformLocation(skidProg, "uHdr")

        shadowProg = linkProgram(shadowVS, shadowFS)
        uShadowVP = GLES30.glGetUniformLocation(shadowProg, "uVP")
        uShadowTex = GLES30.glGetUniformLocation(shadowProg, "uTex")
        uShadowRide = GLES30.glGetUniformLocation(shadowProg, "uRide")
        uShadowWheelF = GLES30.glGetUniformLocation(shadowProg, "uWheelF")
        uShadowWheelR = GLES30.glGetUniformLocation(shadowProg, "uWheelR")

        val vaos = IntArray(3)
        GLES30.glGenVertexArrays(3, vaos, 0)
        smokeVao = vaos[0]; skidVao = vaos[1]; shadowVao = vaos[2]

        val vbos = IntArray(3)
        GLES30.glGenBuffers(3, vbos, 0)
        smokeVbo = vbos[0]; skidVbo = vbos[1]; shadowVbo = vbos[2]

        val smokeStride = PARTICLE_FLOATS_PER_VERT * 4
        GLES30.glBindVertexArray(smokeVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, smokeVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, smokeData.size * 4, null, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, smokeStride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, smokeStride, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, smokeStride, 20)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 3, GLES30.GL_FLOAT, false, smokeStride, 36)

        val skidStride = SKID_FLOATS_PER_VERT * 4
        GLES30.glBindVertexArray(skidVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skidVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, skidData.size * 4, null, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, skidStride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 1, GLES30.GL_FLOAT, false, skidStride, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 1, GLES30.GL_FLOAT, false, skidStride, 16)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, skidStride, 20)
        GLES30.glEnableVertexAttribArray(4)
        GLES30.glVertexAttribPointer(4, 1, GLES30.GL_FLOAT, false, skidStride, 24)

        // 3x3 гибкая контактная тень под машиной (9 вершин, 8 треугольников — облегает любой уклон, крен и перегиб!)
        val shIdx = intArrayOf(
            0, 1, 4, 0, 4, 3,
            1, 2, 5, 1, 5, 4,
            3, 4, 7, 3, 7, 6,
            4, 5, 8, 4, 8, 7
        )
        val ibos = IntArray(1)
        GLES30.glGenBuffers(1, ibos, 0)
        shadowIbo = ibos[0]
        val shIBuf = ByteBuffer.allocateDirect(shIdx.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
        shIBuf.put(shIdx).position(0)

        GLES30.glBindVertexArray(shadowVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, shadowVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, shadowVertData.size * 4, null, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, shadowIbo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, shIdx.size * 4, shIBuf, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 28, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 28, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, 28, 20)
        GLES30.glBindVertexArray(0)

        if (skidCount > 0) {
            skidDirtyMin = 0
            skidDirtyMax = min(skidCount, MAX_SKID_QUADS) - 1
        }
    }

    fun reset() {
        for (i in 0 until MAX_PARTICLES) pActive[i] = false
        activeParticleCount = 0
        for (i in 0 until 4) {
            prevSkidActive[i] = false
            spawnAccum[i] = 0f
            wheelDriftHeat[i] = 0f
            wheelBrakeHeat[i] = 0f
        }
        prevForwardSpeed = 0f
        localSmokeIntensity = 0f
        resetAllRemote()
        skidHead = 0
        skidCount = 0
        skidDirtyMin = Int.MAX_VALUE
        skidDirtyMax = -1
        simClock = 0f
    }

    fun resetAllRemote() {
        for (i in remoteSpawnAccum.indices) {
            remoteSpawnAccum[i] = 0f
            remoteSkidActive[i] = false
        }
    }

    fun update(
        dt: Float,
        physics: VehiclePhysics,
        quality: QualityLevel,
        surfaceHeightAt: (Float, Float) -> Float = { _, _ -> 0f }
    ) {
        if (dt <= 0f) return
        simClock += dt
        val fx = sin(physics.yaw)
        val fz = cos(physics.yaw)
        val lx = fz
        val lz = -fx
        val speed = physics.speed
        val decel = ((prevForwardSpeed - physics.forwardSpeed) / max(dt, 0.001f)).coerceIn(-20f, 40f)
        prevForwardSpeed = physics.forwardSpeed

        // 1. Интеграция активных частиц дыма (пропускаем цикл при 0 активных частиц)
        if (activeParticleCount > 0) {
            val drag = max(0f, 1f - dt * 1.95f)
            var alive = 0
            for (i in 0 until MAX_PARTICLES) {
                if (!pActive[i]) continue
                pAge[i] += dt
                if (pAge[i] >= pLife[i]) {
                    pActive[i] = false
                    continue
                }
                alive++
                pVx[i] *= drag
                pVz[i] *= drag
                val lifeFrac = pAge[i] / pLife[i]
                val liftAcc = (if (pTint[i] > 0.25f) 0.22f else 0.42f) * (1f - lifeFrac * 0.65f)
                pVy[i] = min(1.35f, pVy[i] + dt * liftAcc)
                val swirl = sin(pAge[i] * 3.2f + pTurbulencePhase[i]) * pTurbulenceAmp[i] * lifeFrac
                val swirlZ = cos(pAge[i] * 2.7f + pTurbulencePhase[i]) * pTurbulenceAmp[i] * lifeFrac
                pX[i] += (pVx[i] + swirl) * dt
                pY[i] += pVy[i] * dt
                pZ[i] += (pVz[i] + swirlZ) * dt
                pRot[i] += pRotVel[i] * dt
            }
            activeParticleCount = alive
        }

        val allowParticles = quality.driftParticles
        val allowSkids = quality.skidMarks && quality.maxSkids > 0
        val capParticles = min(MAX_PARTICLES, quality.maxParticles)
        val capSkids = min(MAX_SKID_QUADS, quality.maxSkids)
        if (skidCount > capSkids) {
            skidCount = capSkids
            skidHead = skidHead % max(1, capSkids)
            skidDirtyMin = 0
            skidDirtyMax = skidCount - 1
        }
        val qualityRateScale = when (quality) {
            QualityLevel.LOW -> 0.45f
            QualityLevel.MEDIUM -> 0.72f
            QualityLevel.HIGH -> 1.0f
            QualityLevel.ULTRA -> 1.32f
        }

        // 2. Анализ проскальзывания каждого из 4 колёс
        var peakLocalSmoke = 0f
        for (i in 0 until 4) {
            val w = physics.wheels[i]
            val cfg = w.config
            val isRear = !cfg.isSteerable

            // Точная мировая позиция пятна контакта колеса
            val wx = physics.x + fx * cfg.mountZ + lx * cfg.mountX
            val wz = physics.z + fz * cfg.mountZ + lz * cfg.mountX
            val wyGround = surfaceHeightAt(wx, wz)

            // А. Реальное дрифтовое скольжение и пробуксовка (спокойная езда = 0!)
            val latExcess = max(0f, abs(w.slipAngle) - 0.165f) // ~9.5 deg порог (спокойные повороты не дымят!)
            val spinExcess = if (isRear) max(0f, w.slipRatio - 0.25f) else 0f
            val hbSlip = if (isRear && physics.handbrakeBlend > 0.12f) max(0f, -w.slipRatio - 0.22f) else 0f
            val rawDriftSlip = max(latExcess * 2.15f, max(spinExcess * 1.45f, hbSlip * 1.30f))
            val driftSlip = if (isRear && w.grounded && w.normalLoad > 140f && speed > 2.8f) {
                (rawDriftSlip * min(1f, (speed - 2.2f) / 7.5f)).coerceIn(0f, 1f)
            } else 0f

            // Плавный прогрев задних шин при скольжении (убирает резкие скачки, делает старт дыма живым)
            if (driftSlip > 0.10f) {
                wheelDriftHeat[i] = min(1f, wheelDriftHeat[i] + dt * (2.6f + driftSlip * 3.8f))
            } else {
                wheelDriftHeat[i] = max(0f, wheelDriftHeat[i] - dt * 4.5f)
            }

            // Б. Интенсивное торможение и блокировка колёс (не срабатывает при лёгком обычном нажатии тормоза!)
            val hardBrakeSlip = if (physics.isBraking && w.grounded && w.normalLoad > 140f && speed > 8.5f && w.slipRatio < -0.28f) {
                val slipDepth = ((-w.slipRatio - 0.28f) / 0.65f).coerceIn(0f, 1f)
                val decelFactor = if (w.slipRatio < -0.52f) 1.0f else ((decel - 5.2f) / 6.5f).coerceIn(0f, 1f)
                val spdFactor = ((speed - 8.5f) / 11.0f).coerceIn(0f, 1f)
                (slipDepth * decelFactor * spdFactor).coerceIn(0f, 1f)
            } else 0f

            if (hardBrakeSlip > 0.12f) {
                wheelBrakeHeat[i] = min(1f, wheelBrakeHeat[i] + dt * (5.2f + hardBrakeSlip * 4.5f))
            } else {
                wheelBrakeHeat[i] = max(0f, wheelBrakeHeat[i] - dt * 7.5f)
            }

            // === 3. НЕПРЕРЫВНЫЕ СЛЕДЫ ШИН (TRUE CONNECTED RIBBONS) ===
            // Задние колёса оставляют следы при дрифте/пробуксовке/резком торможении; передние — только при жёсткой блокировке тормоза!
            val skidIntensity = if (isRear) {
                max(driftSlip * (0.35f + 0.65f * wheelDriftHeat[i]), hardBrakeSlip * wheelBrakeHeat[i])
            } else {
                if (hardBrakeSlip > 0.22f) hardBrakeSlip * wheelBrakeHeat[i] * 0.85f else 0f
            }

            if (allowSkids && skidIntensity > 0.12f) {
                val targetAlpha = (0.14f + skidIntensity * 0.62f).coerceIn(0.10f, 0.76f)
                val halfW = if (isRear) 0.155f else 0.132f
                emitConnectedSkid(i, wx, wyGround, wz, halfW, targetAlpha, capSkids)
            } else if (prevSkidActive[i]) {
                // Мягкое сходящее на нет окончание ленты (без резкого обрыва полосы!)
                if (allowSkids && prevSkidAlpha[i] > 0.04f) {
                    val halfW = if (isRear) 0.155f else 0.132f
                    emitConnectedSkid(i, wx, wyGround, wz, halfW, 0f, capSkids)
                }
                prevSkidActive[i] = false
            }

            if (!allowParticles) continue

            // === 4. ОБЪЁМНЫЙ ДЫМ ОТ ЗАДНИХ КОЛЁС ПРИ ДРИФТЕ И ПРОБУКСОВКЕ ===
            val effectiveDrift = driftSlip * (0.28f + 0.72f * wheelDriftHeat[i])
            if (isRear && effectiveDrift > peakLocalSmoke) peakLocalSmoke = effectiveDrift
            val brakeSmokeLvl = hardBrakeSlip * wheelBrakeHeat[i] * 0.65f
            if (brakeSmokeLvl > peakLocalSmoke) peakLocalSmoke = brakeSmokeLvl
            if (isRear && effectiveDrift > 0.10f) {
                val intensityCurve = effectiveDrift * effectiveDrift * 0.58f + effectiveDrift * 0.42f
                // От тонкой струйки при слабом скольжении до густого объёмного шлейфа при глубоком дрифте
                val rate = (5.5f + 27.0f * intensityCurve) * qualityRateScale
                spawnAccum[i] += dt * rate

                val tireTangSpeed = (w.angularVelocity * cfg.radius - physics.forwardSpeed).coerceIn(-6f, 14f)
                val wheelBackKick = tireTangSpeed * 0.22f
                val latKick = (-physics.lateralSpeed * 0.18f).coerceIn(-2.4f, 2.4f)

                while (spawnAccum[i] >= 1f) {
                    spawnAccum[i] -= 1f
                    val wispy = nextRand() < 0.36f
                    val pAlpha = if (wispy) {
                        (0.11f + intensityCurve * 0.18f).coerceIn(0.09f, 0.30f)
                    } else {
                        (0.17f + intensityCurve * 0.34f).coerceIn(0.14f, 0.52f)
                    }
                    // Спавн сразу позади пятна контакта заднего колеса, чтобы дым вырывался из-под арки
                    val jitterLat = (nextRand() - 0.5f) * 0.22f
                    val jitterLon = -0.18f - nextRand() * 0.18f
                    spawnParticle(
                        capParticles = capParticles,
                        x = wx + fx * jitterLon + lx * jitterLat,
                        floorY = wyGround,
                        y = wyGround + 0.11f + nextRand() * 0.07f,
                        z = wz + fz * jitterLon + lz * jitterLat,
                        vx = physics.vx * 0.22f - fx * wheelBackKick + lx * latKick + (nextRand() - 0.5f) * 1.15f,
                        vy = (if (wispy) 0.36f else 0.22f) + nextRand() * (0.28f + intensityCurve * 0.24f),
                        vz = physics.vz * 0.22f - fz * wheelBackKick + lz * latKick + (nextRand() - 0.5f) * 1.15f,
                        life = (if (wispy) 1.35f else 1.05f) + nextRand() * (0.55f + intensityCurve * 0.45f),
                        size0 = (if (wispy) 0.30f else 0.24f) + intensityCurve * 0.18f,
                        size1 = (if (wispy) 1.85f else 1.35f) + intensityCurve * 1.45f,
                        alpha = pAlpha,
                        rot = nextRand() * (2f * PI.toFloat()),
                        rotVel = (nextRand() - 0.5f) * 1.85f,
                        turbPhase = nextRand() * (2f * PI.toFloat()),
                        turbAmp = 0.25f + intensityCurve * 0.55f,
                        tint = 0f
                    )
                }
            } else if (hardBrakeSlip > 0.16f && wheelBrakeHeat[i] > 0.18f) {
                // === 5. КОРОТКИЕ ЭФФЕКТЫ ДЫМА ПРИ ИНТЕНСИВНОМ ТОРМОЖЕНИИ И БЛОКИРОВКЕ КОЛЁС ===
                val lockStrength = (hardBrakeSlip * wheelBrakeHeat[i]).coerceIn(0f, 1f)
                val rate = (6.0f + 16.0f * lockStrength) * qualityRateScale
                spawnAccum[i] += dt * rate
                while (spawnAccum[i] >= 1f) {
                    spawnAccum[i] -= 1f
                    spawnParticle(
                        capParticles = capParticles,
                        x = wx - fx * 0.12f + (nextRand() - 0.5f) * 0.18f,
                        floorY = wyGround,
                        y = wyGround + 0.09f + nextRand() * 0.05f,
                        z = wz - fz * 0.12f + (nextRand() - 0.5f) * 0.18f,
                        vx = physics.vx * 0.14f + (nextRand() - 0.5f) * 0.80f,
                        vy = 0.16f + nextRand() * 0.22f,
                        vz = physics.vz * 0.14f + (nextRand() - 0.5f) * 0.80f,
                        life = 0.34f + nextRand() * (0.24f + lockStrength * 0.20f),
                        size0 = 0.20f + lockStrength * 0.12f,
                        size1 = 0.78f + lockStrength * 0.65f,
                        alpha = (0.14f + lockStrength * 0.28f).coerceIn(0.12f, 0.42f),
                        rot = nextRand() * (2f * PI.toFloat()),
                        rotVel = (nextRand() - 0.5f) * 1.7f,
                        turbPhase = nextRand() * (2f * PI.toFloat()),
                        turbAmp = 0.18f + lockStrength * 0.25f,
                        tint = 0.5f
                    )
                }
            } else {
                // Сброс накопителя при спокойной езде — гарантирует мгновенную тишину без задержек
                spawnAccum[i] = 0f
            }
        }
        localSmokeIntensity = peakLocalSmoke.coerceIn(0f, 1f)
    }

    /**
     * Генерирует объёмный дым из-под задних колёс и следы резины на асфальте для машины соперника в LAN.
     * Работает через те же общие буферы частиц и следов (0 аллокаций в кадре).
     */
    fun emitRemoteDrift(
        dt: Float,
        slot: Int,
        carX: Float,
        carZ: Float,
        carVx: Float,
        carVz: Float,
        carYaw: Float,
        rearHalfTrack: Float,
        rearWheelZ: Float,
        smokeIntensity: Float,
        braking: Boolean,
        quality: QualityLevel,
        surfaceHeightAt: (Float, Float) -> Float
    ) {
        if (dt <= 0f || slot !in 0 until LocalMultiplayer.MAX_PLAYERS) return
        val allowParticles = quality.driftParticles
        val allowSkids = quality.skidMarks && quality.maxSkids > 0
        val capParticles = min(MAX_PARTICLES, quality.maxParticles)
        val capSkids = min(MAX_SKID_QUADS, quality.maxSkids)
        val qualityRateScale = when (quality) {
            QualityLevel.LOW -> 0.40f
            QualityLevel.MEDIUM -> 0.62f
            QualityLevel.HIGH -> 0.80f
            QualityLevel.ULTRA -> 1.00f
        }

        val fx = sin(carYaw)
        val fz = cos(carYaw)
        val lx = fz
        val lz = -fx
        val clampedSmoke = smokeIntensity.coerceIn(0f, 1f)

        for (sideIdx in 0..1) {
            val rIdx = slot * 2 + sideIdx
            val side = if (sideIdx == 0) 1f else -1f
            val wx = carX + fx * rearWheelZ + lx * (side * rearHalfTrack)
            val wz = carZ + fz * rearWheelZ + lz * (side * rearHalfTrack)
            val wyGround = surfaceHeightAt(wx, wz)

            // 1. Непрерывные следы задних шин соперника на мокром асфальте
            if (allowSkids && clampedSmoke > 0.14f) {
                val targetAlpha = (0.12f + clampedSmoke * 0.52f).coerceIn(0.10f, 0.66f)
                emitRemoteConnectedSkid(rIdx, wx, wyGround, wz, 0.150f, targetAlpha, capSkids)
            } else if (remoteSkidActive[rIdx]) {
                if (allowSkids && remoteSkidAlpha[rIdx] > 0.04f) {
                    emitRemoteConnectedSkid(rIdx, wx, wyGround, wz, 0.150f, 0f, capSkids)
                }
                remoteSkidActive[rIdx] = false
            }

            // 2. Объёмный дрифт-дым из-под задних арок соперника
            if (allowParticles && clampedSmoke > 0.10f) {
                val intensityCurve = clampedSmoke * clampedSmoke * 0.58f + clampedSmoke * 0.42f
                val rate = (4.5f + 20.0f * intensityCurve) * qualityRateScale
                remoteSpawnAccum[rIdx] += dt * rate
                val latSpeed = carVx * lx + carVz * lz
                val latKick = (-latSpeed * 0.16f).coerceIn(-2.2f, 2.2f)
                val tintVal = if (braking && clampedSmoke < 0.45f) 0.4f else 0f

                while (remoteSpawnAccum[rIdx] >= 1f) {
                    remoteSpawnAccum[rIdx] -= 1f
                    val wispy = nextRand() < 0.38f
                    val pAlpha = if (wispy) {
                        (0.10f + intensityCurve * 0.16f).coerceIn(0.08f, 0.28f)
                    } else {
                        (0.15f + intensityCurve * 0.30f).coerceIn(0.12f, 0.46f)
                    }
                    val jitterLat = (nextRand() - 0.5f) * 0.22f
                    val jitterLon = -0.18f - nextRand() * 0.18f
                    spawnParticle(
                        capParticles = capParticles,
                        x = wx + fx * jitterLon + lx * jitterLat,
                        floorY = wyGround,
                        y = wyGround + 0.11f + nextRand() * 0.07f,
                        z = wz + fz * jitterLon + lz * jitterLat,
                        vx = carVx * 0.20f - fx * 1.4f + lx * latKick + (nextRand() - 0.5f) * 1.10f,
                        vy = (if (wispy) 0.34f else 0.22f) + nextRand() * (0.26f + intensityCurve * 0.22f),
                        vz = carVz * 0.20f - fz * 1.4f + lz * latKick + (nextRand() - 0.5f) * 1.10f,
                        life = (if (wispy) 1.25f else 0.98f) + nextRand() * (0.50f + intensityCurve * 0.40f),
                        size0 = (if (wispy) 0.28f else 0.23f) + intensityCurve * 0.16f,
                        size1 = (if (wispy) 1.75f else 1.28f) + intensityCurve * 1.35f,
                        alpha = pAlpha,
                        rot = nextRand() * (2f * PI.toFloat()),
                        rotVel = (nextRand() - 0.5f) * 1.80f,
                        turbPhase = nextRand() * (2f * PI.toFloat()),
                        turbAmp = 0.24f + intensityCurve * 0.50f,
                        tint = tintVal
                    )
                }
            } else {
                remoteSpawnAccum[rIdx] = 0f
            }
        }
    }

    private fun emitRemoteConnectedSkid(
        rIdx: Int,
        wx: Float,
        wyGround: Float,
        wz: Float,
        halfW: Float,
        newAlpha: Float,
        capSkids: Int
    ) {
        if (capSkids <= 0) return
        if (!remoteSkidActive[rIdx]) {
            remoteSkidActive[rIdx] = true
            remoteSkidCenterX[rIdx] = wx
            remoteSkidCenterZ[rIdx] = wz
            remoteSkidLeftX[rIdx] = wx
            remoteSkidLeftZ[rIdx] = wz
            remoteSkidRightX[rIdx] = wx
            remoteSkidRightZ[rIdx] = wz
            remoteSkidY[rIdx] = wyGround + 0.012f
            remoteSkidAlpha[rIdx] = 0f
            remoteSkidAlongV[rIdx] = 0f
            remoteSkidTime[rIdx] = simClock
            return
        }

        val dx = wx - remoteSkidCenterX[rIdx]
        val dz = wz - remoteSkidCenterZ[rIdx]
        val dist = sqrt(dx * dx + dz * dz)
        if (dist < 0.16f) return
        if (dist > 3.8f) {
            remoteSkidActive[rIdx] = false
            return
        }

        val invD = 1f / dist
        val dirX = dx * invD
        val dirZ = dz * invD
        val perpX = -dirZ * halfW
        val perpZ = dirX * halfW

        val newLeftX = wx - perpX
        val newLeftZ = wz - perpZ
        val newRightX = wx + perpX
        val newRightZ = wz + perpZ
        val newAlongV = remoteSkidAlongV[rIdx] + dist

        val oldLeftX: Float; val oldLeftZ: Float
        val oldRightX: Float; val oldRightZ: Float
        if (remoteSkidAlpha[rIdx] <= 0.001f) {
            oldLeftX = remoteSkidCenterX[rIdx] - perpX
            oldLeftZ = remoteSkidCenterZ[rIdx] - perpZ
            oldRightX = remoteSkidCenterX[rIdx] + perpX
            oldRightZ = remoteSkidCenterZ[rIdx] + perpZ
        } else {
            oldLeftX = remoteSkidLeftX[rIdx]
            oldLeftZ = remoteSkidLeftZ[rIdx]
            oldRightX = remoteSkidRightX[rIdx]
            oldRightZ = remoteSkidRightZ[rIdx]
        }

        val slot = skidHead % capSkids
        val base = slot * 6 * SKID_FLOATS_PER_VERT
        val y0 = remoteSkidY[rIdx]
        val y1 = wyGround + 0.012f
        val t0 = remoteSkidTime[rIdx]
        val t1 = simClock
        val a0 = remoteSkidAlpha[rIdx]
        val a1 = newAlpha
        val v0 = remoteSkidAlongV[rIdx]
        val v1 = newAlongV

        var o = base
        o = skidVertex(o, oldLeftX, y0, oldLeftZ, 0f, v0, t0, a0)
        o = skidVertex(o, oldRightX, y0, oldRightZ, 1f, v0, t0, a0)
        o = skidVertex(o, newRightX, y1, newRightZ, 1f, v1, t1, a1)
        o = skidVertex(o, oldLeftX, y0, oldLeftZ, 0f, v0, t0, a0)
        o = skidVertex(o, newRightX, y1, newRightZ, 1f, v1, t1, a1)
        skidVertex(o, newLeftX, y1, newLeftZ, 0f, v1, t1, a1)
        remoteSkidY[rIdx] = y1

        if (slot < skidDirtyMin) skidDirtyMin = slot
        if (slot > skidDirtyMax) skidDirtyMax = slot
        skidHead = (slot + 1) % capSkids
        if (skidCount < capSkids) skidCount++ else skidCount = capSkids

        remoteSkidCenterX[rIdx] = wx
        remoteSkidCenterZ[rIdx] = wz
        remoteSkidLeftX[rIdx] = newLeftX
        remoteSkidLeftZ[rIdx] = newLeftZ
        remoteSkidRightX[rIdx] = newRightX
        remoteSkidRightZ[rIdx] = newRightZ
        remoteSkidAlpha[rIdx] = newAlpha
        remoteSkidAlongV[rIdx] = newAlongV
        remoteSkidTime[rIdx] = t1
    }

    private fun skidVertex(offset: Int, x: Float, y: Float, z: Float, u: Float, v: Float, time: Float, alpha: Float): Int {
        var o = offset
        skidData[o++] = x; skidData[o++] = y; skidData[o++] = z
        skidData[o++] = u; skidData[o++] = v
        skidData[o++] = time; skidData[o++] = alpha
        return o
    }

    private fun spawnParticle(
        capParticles: Int,
        x: Float, y: Float, z: Float, floorY: Float,
        vx: Float, vy: Float, vz: Float,
        life: Float, size0: Float, size1: Float, alpha: Float,
        rot: Float, rotVel: Float, turbPhase: Float, turbAmp: Float, tint: Float
    ) {
        if (capParticles <= 0) return
        val idx = pCursor % capParticles
        pCursor = (pCursor + 1) % capParticles
        if (!pActive[idx]) activeParticleCount++
        pActive[idx] = true
        pFloor[idx] = floorY
        pX[idx] = x; pY[idx] = y; pZ[idx] = z
        pVx[idx] = vx; pVy[idx] = vy; pVz[idx] = vz
        pAge[idx] = 0f
        pLife[idx] = life
        pSize0[idx] = size0
        pSize1[idx] = size1
        pAlpha[idx] = alpha
        pRot[idx] = rot
        pRotVel[idx] = rotVel
        pTurbulencePhase[idx] = turbPhase
        pTurbulenceAmp[idx] = turbAmp
        pTint[idx] = tint
        pVariant[idx] = (nextRand() * 4f).toInt().coerceIn(0, 3)
        pFlip[idx] = nextRand() < 0.5f
    }

    /**
     * Строит бесшовную ленту следа резины строго по траектории движения колеса:
     * каждый новый сегмент стыкуется вершина-в-вершину с предыдущим (без разрывов и треугольных щелей в шпильках).
     */
    private fun emitConnectedSkid(
        wheelIdx: Int,
        wx: Float,
        wyGround: Float,
        wz: Float,
        halfW: Float,
        newAlpha: Float,
        capSkids: Int
    ) {
        if (capSkids <= 0) return
        if (!prevSkidActive[wheelIdx]) {
            prevSkidActive[wheelIdx] = true
            prevSkidCenterX[wheelIdx] = wx
            prevSkidCenterZ[wheelIdx] = wz
            prevSkidLeftX[wheelIdx] = wx
            prevSkidLeftZ[wheelIdx] = wz
            prevSkidRightX[wheelIdx] = wx
            prevSkidRightZ[wheelIdx] = wz
            prevSkidY[wheelIdx] = wyGround + 0.012f
            prevSkidAlpha[wheelIdx] = 0f // Первая вершина всегда плавно появляется из 0!
            prevSkidAlongV[wheelIdx] = 0f
            prevSkidTime[wheelIdx] = simClock
            return
        }

        val dx = wx - prevSkidCenterX[wheelIdx]
        val dz = wz - prevSkidCenterZ[wheelIdx]
        val dist = sqrt(dx * dx + dz * dz)
        if (dist < 0.14f) return
        if (dist > 3.6f) {
            // Защита от телепортации при сбросе машины (кнопка R)
            prevSkidActive[wheelIdx] = false
            return
        }

        val invD = 1f / dist
        val dirX = dx * invD
        val dirZ = dz * invD
        val perpX = -dirZ * halfW
        val perpZ = dirX * halfW

        val newLeftX = wx - perpX
        val newLeftZ = wz - perpZ
        val newRightX = wx + perpX
        val newRightZ = wz + perpZ
        val newAlongV = prevSkidAlongV[wheelIdx] + dist

        // Если это самый первый реальный сегмент полосы, формируем стартовый перпендикуляр из точки касания
        val oldLeftX: Float
        val oldLeftZ: Float
        val oldRightX: Float
        val oldRightZ: Float
        if (prevSkidAlpha[wheelIdx] <= 0.001f) {
            oldLeftX = prevSkidCenterX[wheelIdx] - perpX
            oldLeftZ = prevSkidCenterZ[wheelIdx] - perpZ
            oldRightX = prevSkidCenterX[wheelIdx] + perpX
            oldRightZ = prevSkidCenterZ[wheelIdx] + perpZ
        } else {
            oldLeftX = prevSkidLeftX[wheelIdx]
            oldLeftZ = prevSkidLeftZ[wheelIdx]
            oldRightX = prevSkidRightX[wheelIdx]
            oldRightZ = prevSkidRightZ[wheelIdx]
        }

        val slot = skidHead % capSkids
        val base = slot * 6 * SKID_FLOATS_PER_VERT
        val y0 = prevSkidY[wheelIdx]
        val y1 = wyGround + 0.012f
        val t0 = prevSkidTime[wheelIdx]
        val t1 = simClock
        val a0 = prevSkidAlpha[wheelIdx]
        val a1 = newAlpha
        val v0 = prevSkidAlongV[wheelIdx]
        val v1 = newAlongV

        var o = base
        o = skidVertex(o, oldLeftX, y0, oldLeftZ, 0f, v0, t0, a0)
        o = skidVertex(o, oldRightX, y0, oldRightZ, 1f, v0, t0, a0)
        o = skidVertex(o, newRightX, y1, newRightZ, 1f, v1, t1, a1)
        o = skidVertex(o, oldLeftX, y0, oldLeftZ, 0f, v0, t0, a0)
        o = skidVertex(o, newRightX, y1, newRightZ, 1f, v1, t1, a1)
        skidVertex(o, newLeftX, y1, newLeftZ, 0f, v1, t1, a1)
        prevSkidY[wheelIdx] = y1

        if (slot < skidDirtyMin) skidDirtyMin = slot
        if (slot > skidDirtyMax) skidDirtyMax = slot

        skidHead = (slot + 1) % capSkids
        if (skidCount < capSkids) skidCount++ else skidCount = capSkids

        prevSkidCenterX[wheelIdx] = wx
        prevSkidCenterZ[wheelIdx] = wz
        prevSkidLeftX[wheelIdx] = newLeftX
        prevSkidLeftZ[wheelIdx] = newLeftZ
        prevSkidRightX[wheelIdx] = newRightX
        prevSkidRightZ[wheelIdx] = newRightZ
        prevSkidAlpha[wheelIdx] = newAlpha
        prevSkidAlongV[wheelIdx] = newAlongV
        prevSkidTime[wheelIdx] = t1
    }

    fun drawGroundOverlays(
        vp: FloatArray,
        carX: Float, carZ: Float, carYaw: Float,
        shadowTexId: Int,
        hdrOutput: Boolean,
        drawSkids: Boolean,
        carY: Float = 0f,
        wheelFrontX: Float = 0.82f,
        wheelFrontZ: Float = 1.34f,
        wheelRearX: Float = 0.81f,
        wheelRearZ: Float = -1.34f,
        bodyScaleX: Float = 1.0f,
        bodyScaleZ: Float = 1.0f,
        carGroundY: Float = 0f,
        surfaceHeightAt: (Float, Float) -> Float = { _, _ -> carGroundY }
    ) {
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        if (drawSkids && skidCount > 0) {
            GLES30.glBindVertexArray(skidVao)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skidVbo)

            // Выгружаем в GPU только реально добавленные/изменённые сегменты ленты (экономия шины памяти Android!)
            if (skidDirtyMin <= skidDirtyMax) {
                val floatsPerQuad = 6 * SKID_FLOATS_PER_VERT
                val startFloat = skidDirtyMin * floatsPerQuad
                val quadSpan = (skidDirtyMax - skidDirtyMin + 1)
                val countFloats = quadSpan * floatsPerQuad
                skidBuf.position(0)
                skidBuf.put(skidData, startFloat, countFloats)
                skidBuf.position(0)
                GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, startFloat * 4, countFloats * 4, skidBuf)
                skidDirtyMin = Int.MAX_VALUE
                skidDirtyMax = -1
            }

            GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
            GLES30.glPolygonOffset(-1.6f, -1.6f)
            GLES30.glUseProgram(skidProg)
            GLES30.glUniformMatrix4fv(uSkidVP, 1, false, vp, 0)
            GLES30.glUniform1f(uSkidTime, simClock)
            GLES30.glUniform1f(uSkidHdr, if (hdrOutput) 1f else 0f)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, skidCount * 6)
            GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
        }

        // Обновляем 9 вершин 3x3 контактной тени строго по реальной высоте асфальта под каждым углом кузова
        val ride = carY - carGroundY
        val spread = 1.0f + ride.coerceIn(-0.04f, 0.10f) * 0.45f
        val hw = 1.48f * bodyScaleX * spread
        val hl = 2.95f * bodyScaleZ * spread
        val sYaw = sin(carYaw)
        val cYaw = cos(carYaw)
        var vo = 0
        for (iz in 0..2) {
            val vFrac = iz * 0.5f
            val ly = (iz - 1) * hl
            for (ix in 0..2) {
                val uFrac = ix * 0.5f
                val lx = (ix - 1) * hw
                val wx = carX + lx * cYaw + ly * sYaw + 0.05f
                val wz = carZ - lx * sYaw + ly * cYaw - 0.09f
                val wy = surfaceHeightAt(wx, wz) + 0.026f
                shadowVertData[vo++] = wx
                shadowVertData[vo++] = wy
                shadowVertData[vo++] = wz
                shadowVertData[vo++] = uFrac
                shadowVertData[vo++] = vFrac
                shadowVertData[vo++] = lx
                shadowVertData[vo++] = ly
            }
        }
        shadowVertBuf.position(0)
        shadowVertBuf.put(shadowVertData, 0, 63)
        shadowVertBuf.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, shadowVbo)
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, 63 * 4, shadowVertBuf)

        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glPolygonOffset(-3.2f, -3.2f)
        GLES30.glUseProgram(shadowProg)
        GLES30.glUniformMatrix4fv(uShadowVP, 1, false, vp, 0)
        GLES30.glUniform1f(uShadowRide, ride)
        GLES30.glUniform2f(uShadowWheelF, wheelFrontX, wheelFrontZ)
        GLES30.glUniform2f(uShadowWheelR, wheelRearX, wheelRearZ)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTexId)
        GLES30.glUniform1i(uShadowTex, 0)
        GLES30.glBindVertexArray(shadowVao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, 24, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)

        GLES30.glBindVertexArray(0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /** Отрисовка контактной тени для машины соперника в LAN (1 лёгкий draw call). */
    fun drawContactShadowOnly(
        vp: FloatArray,
        carX: Float, carZ: Float, carYaw: Float,
        shadowTexId: Int,
        carY: Float,
        carGroundY: Float,
        bodyScaleX: Float = 1.0f,
        bodyScaleZ: Float = 1.0f,
        surfaceHeightAt: (Float, Float) -> Float = { _, _ -> carGroundY }
    ) {
        drawGroundOverlays(
            vp = vp,
            carX = carX, carZ = carZ, carYaw = carYaw,
            shadowTexId = shadowTexId,
            hdrOutput = false,
            drawSkids = false,
            carY = carY,
            bodyScaleX = bodyScaleX,
            bodyScaleZ = bodyScaleZ,
            carGroundY = carGroundY,
            surfaceHeightAt = surfaceHeightAt
        )
    }

    private fun smokeVertex(
        offset: Int, x: Float, y: Float, z: Float, u: Float, v: Float, lx: Float, ly: Float,
        c: Float, s: Float, signedTint: Float, alpha: Float, floorY: Float
    ): Int {
        var o = offset
        smokeData[o++] = x; smokeData[o++] = y; smokeData[o++] = z
        smokeData[o++] = u; smokeData[o++] = v
        smokeData[o++] = c; smokeData[o++] = s
        smokeData[o++] = signedTint; smokeData[o++] = alpha
        smokeData[o++] = lx; smokeData[o++] = ly; smokeData[o++] = y - floorY
        return o
    }

    fun drawSmoke(
        vp: FloatArray,
        camX: Float, camY: Float, camZ: Float,
        camRightX: Float, camRightY: Float, camRightZ: Float,
        camUpX: Float, camUpY: Float, camUpZ: Float,
        tailLX: Float, tailLY: Float, tailLZ: Float,
        tailRX: Float, tailRY: Float, tailRZ: Float,
        lamp0X: Float, lamp0Y: Float, lamp0Z: Float,
        lamp0R: Float, lamp0G: Float, lamp0B: Float,
        lamp1X: Float, lamp1Y: Float, lamp1Z: Float,
        lamp1R: Float, lamp1G: Float, lamp1B: Float,
        flameX: Float, flameY: Float, flameZ: Float,
        flameInt: Float,
        braking: Boolean,
        smokeTexId: Int,
        hdrOutput: Boolean,
        touge: Boolean, tunnel: Float,
        exposure: FloatArray, contrast: Float
    ) {
        if (activeParticleCount <= 0) return
        // 1. Собираем список активных частиц и считаем квадрат расстояния до камеры
        var nActive = 0
        for (i in 0 until MAX_PARTICLES) {
            if (!pActive[i]) continue
            val dx = pX[i] - camX
            val dy = pY[i] - camY
            val dz = pZ[i] - camZ
            val distanceSq = dx * dx + dy * dy + dz * dz
            if (distanceSq > 12544f) continue
            sortIndices[nActive] = i
            sortDistSq[nActive] = distanceSq
            nActive++
        }
        if (nActive == 0) return

        // 2. Сортировка вставками от дальних к ближним (back-to-front, 0 аллокаций) — убирает мерцание прозрачности!
        for (k in 1 until nActive) {
            val keyIdx = sortIndices[k]
            val keyD = sortDistSq[k]
            var j = k - 1
            while (j >= 0 && sortDistSq[j] < keyD) {
                sortIndices[j + 1] = sortIndices[j]
                sortDistSq[j + 1] = sortDistSq[j]
                j--
            }
            sortIndices[j + 1] = keyIdx
            sortDistSq[j + 1] = keyD
        }

        // 3. Построение ориентированных к камере вершин с 4 вариантами облаков из 2x2 атласа
        var o = 0
        var activeQuads = 0
        val pad = 0.012f
        for (k in 0 until nActive) {
            val i = sortIndices[k]
            val t = (pAge[i] / pLife[i]).coerceIn(0f, 1f)
            // Плавное нарастание при появлении и естественное рассеивание в конце жизни
            val fadeIn = min(1f, t * 5.0f)
            val rem = 1f - t
            val fadeOut = rem * rem * (0.42f + 0.58f * rem)
            // Ограничиваем пересвет при пролёте камеры через дым и растворяем дальние клубы.
            val near = ((sortDistSq[k] - 0.09f) * 0.55f).coerceIn(0f, 1f)
            val far = ((12544f - sortDistSq[k]) / 7360f).coerceIn(0f, 1f)
            val alpha = pAlpha[i] * fadeIn * fadeOut * near * far
            if (alpha < 0.005f) continue

            val halfSz = (pSize0[i] + (pSize1[i] - pSize0[i]) * sqrt(t)) * 0.5f
            val cRot = cos(pRot[i])
            val sRot = sin(pRot[i])
            val ca = cRot * halfSz
            val sa = sRot * halfSz

            val rx = camRightX * ca + camUpX * sa
            val ry = camRightY * ca + camUpY * sa
            val rz = camRightZ * ca + camUpZ * sa

            val ux = -camRightX * sa + camUpX * ca
            val uy = -camRightY * sa + camUpY * ca
            val uz = -camRightZ * sa + camUpZ * ca

            val cx = pX[i]
            // Приподнимаем центр крупного клуба так, чтобы он клубился над дорогой, а не тонул в асфальте
            val cy = max(pY[i], pFloor[i] + halfSz * 0.36f)
            val cz = pZ[i]

            val brightness = if (pTint[i] > 0.25f) 0.76f else 1f
            val signedTint = if (pFlip[i]) -brightness else brightness

            val variant = pVariant[i]
            val colIdx = variant and 1
            val rowIdx = (variant ushr 1) and 1
            val uMin = colIdx * 0.5f + pad
            val uMax = (colIdx + 1) * 0.5f - pad
            val vMin = rowIdx * 0.5f + pad
            val vMax = (rowIdx + 1) * 0.5f - pad
            val uL = if (pFlip[i]) uMax else uMin
            val uR = if (pFlip[i]) uMin else uMax

            val x0 = cx - rx - ux; val y0 = cy - ry - uy; val z0 = cz - rz - uz
            val x1 = cx + rx - ux; val y1 = cy + ry - uy; val z1 = cz + rz - uz
            val x2 = cx + rx + ux; val y2 = cy + ry + uy; val z2 = cz + rz + uz
            val x3 = cx - rx + ux; val y3 = cy - ry + uy; val z3 = cz - rz + uz

            // localBillboard (-1..+1) в неповёрнутых осях камеры для корректного 3D-освещения
            val l0x = -cRot + sRot; val l0y = -sRot - cRot
            val l1x =  cRot + sRot; val l1y =  sRot - cRot
            val l2x =  cRot - sRot; val l2y =  sRot + cRot
            val l3x = -cRot - sRot; val l3y = -sRot + cRot

            o = smokeVertex(o, x0, y0, z0, uL, vMax, l0x, l0y, cRot, sRot, signedTint, alpha, pFloor[i])
            o = smokeVertex(o, x1, y1, z1, uR, vMax, l1x, l1y, cRot, sRot, signedTint, alpha, pFloor[i])
            o = smokeVertex(o, x2, y2, z2, uR, vMin, l2x, l2y, cRot, sRot, signedTint, alpha, pFloor[i])
            o = smokeVertex(o, x0, y0, z0, uL, vMax, l0x, l0y, cRot, sRot, signedTint, alpha, pFloor[i])
            o = smokeVertex(o, x2, y2, z2, uR, vMin, l2x, l2y, cRot, sRot, signedTint, alpha, pFloor[i])
            o = smokeVertex(o, x3, y3, z3, uL, vMin, l3x, l3y, cRot, sRot, signedTint, alpha, pFloor[i])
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
        GLES30.glUniform3f(uSmokeCamRight, camRightX, camRightY, camRightZ)
        GLES30.glUniform3f(uSmokeCamUp, camUpX, camUpY, camUpZ)
        GLES30.glUniform3f(uSmokeCamPos, camX, camY, camZ)
        GLES30.glUniform3f(uSmokeTailL, tailLX, tailLY, tailLZ)
        GLES30.glUniform3f(uSmokeTailR, tailRX, tailRY, tailRZ)
        GLES30.glUniform3f(uSmokeLamp0Pos, lamp0X, lamp0Y, lamp0Z)
        GLES30.glUniform3f(uSmokeLamp0Col, lamp0R, lamp0G, lamp0B)
        GLES30.glUniform3f(uSmokeLamp1Pos, lamp1X, lamp1Y, lamp1Z)
        GLES30.glUniform3f(uSmokeLamp1Col, lamp1R, lamp1G, lamp1B)
        GLES30.glUniform3f(uSmokeFlamePos, flameX, flameY, flameZ)
        GLES30.glUniform1f(uSmokeFlameInt, flameInt)
        GLES30.glUniform1f(uSmokeBrake, if (braking) 1f else 0f)
        GLES30.glUniform1f(uSmokeHdr, if (hdrOutput) 1f else 0f)
        GLES30.glUniform2f(uSmokeScene, if (touge) 1f else 0f, tunnel)
        GLES30.glUniform4f(uSmokeDisplay, exposure[0], exposure[1], exposure[2], contrast)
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

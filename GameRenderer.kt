package com.example.shutoku

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class GameRenderer(private val context: Context) : GLSurfaceView.Renderer {
    private val track = Track()
    private val car = Car(track)
    private val sound = SoundEngine()
    private val texManager = TextureManager()
    val orbitalCamera = OrbitalCamera()
    private val frustum = FrustumCuller()
    private val shadowMapper = ShadowMapper()
    private val postProcessor = PostProcessor()
    private val driftEffects = DriftEffects()
    private val sparksEffect = CollisionSparksEffect()
    private val exhaustFlame = ExhaustFlameEffect()
    private val landmarkProps = LandmarkPropManager()

    private var cityTextures: CityTextures? = null
    private var activeTexTier = -1
    private var activeShadowSize = -1
    private var cityWorld: CityWorld? = null
    private var carAssembly: CarAssembly? = null
    private var loadError: String? = null
    private var skyVao = 0

    // Шейдер мира (GGX асфальт с нормал-мапой и анти-тайлингом, 6 фасадов, читаемые указатели)
    private var worldProg = 0
    private var wVP = 0
    private var wCam = 0
    private var wTime = 0
    private var wMatType = 0
    private var wAlbedo = 0
    private var wAux = 0
    private var wNormalDetail = 0
    private var wWetEnabled = 0
    private var wMicroDetail = 0
    private var wQualityTier = 0
    private var wHdr = 0
    private var wTunnelFactor = 0
    private var wLampCount = 0
    private var wNeonCount = 0
    private var wLamps = 0
    private var wLampCols = 0
    private var wNeonPos = 0
    private var wNeonCol = 0
    private var wHeadL = 0
    private var wHeadR = 0
    private var wHeadDir = 0
    private var wTailPos = 0
    private var wBrake = 0
    private var wReverse = 0
    private var wFlamePos = 0
    private var wFlameInt = 0
    private var wLightVP = 0
    private var wShadowMap = 0
    private var wShadowEnabled = 0
    private var wShadowTexel = 0

    // Шейдер Nissan Silvia S15 (двухслойный GGX металлик + Clearcoat + Micro-Flake + Tokyo Night IBL)
    private var modelProg = 0
    private var mVP = 0
    private var mModel = 0
    private var mCam = 0
    private var mLampCount = 0
    private var mNeonCount = 0
    private var mQualityTier = 0
    private var mTunnelFactor = 0
    private var mLamps = 0
    private var mLampCols = 0
    private var mNeonPos = 0
    private var mNeonCol = 0
    private var mTex = 0
    private var mHasTex = 0
    private var mIgnoreTexAlpha = 0
    private var mAlphaMode = 0
    private var mAlphaCutoff = 0
    private var mBaseColor = 0
    private var mOpacity = 0
    private var mMetallic = 0
    private var mRoughness = 0
    private var mClearcoat = 0
    private var mEmissive = 0
    private var mUnlitNightMix = 0
    private var mFlamePos = 0
    private var mFlameInt = 0
    private var mLightVP = 0
    private var mShadowMap = 0
    private var mShadowEnabled = 0
    private var mShadowTexel = 0
    private var mHdr = 0

    // Шейдер ночного неба Токио
    private var skyProg = 0
    private var uSkyFwd = 0
    private var uSkyRight = 0
    private var uSkyUp = 0
    private var uSkyTanFov = 0
    private var uSkyAspect = 0
    private var uSkyTime = 0
    private var uSkyHdr = 0

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val lampPosBuf = FloatArray(24)
    private val lampColBuf = FloatArray(24)
    private val neonPosBuf = FloatArray(12)
    private val neonColBuf = FloatArray(12)
    private val pickIdx = IntArray(8)
    private val pickDist = FloatArray(8)

    private var surfaceW = 1
    private var surfaceH = 1
    private var aspect = 1.8f
    private var last = 0L
    private var startNs = 0L
    private var glReady = false
    private var frameCounter = 0
    private var pendingLandmarkLoad = false

    @Volatile var hud: String = "ЗАГРУЗКА SHUTOKU..."

    fun reportExternalError(msg: String) {
        if (loadError == null) loadError = msg
        hud = loadError ?: msg
    }

    fun pauseSound() = sound.stop()
    fun resumeSound() = sound.start()

    // === 1. ШЕЙДЕР НОЧНОГО НЕБА ТОКИО ===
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
uniform float uHdr;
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

    vec3 zenith = vec3(0.005, 0.010, 0.026);
    vec3 midSky = vec3(0.013, 0.023, 0.048);
    vec3 horizon = vec3(0.022, 0.030, 0.048);
    vec3 cityGlow = vec3(0.088, 0.058, 0.036);

    vec3 col = mix(horizon, midSky, pow(y, 0.45));
    col = mix(col, zenith, smoothstep(0.18, 0.85, y));
    col += cityGlow * exp(-y * 9.0) * 0.56;

    vec3 moonDir = normalize(vec3(-0.32, 0.36, 0.87));
    float mDot = max(dot(dir, moonDir), 0.0);
    float moonDisc = smoothstep(0.9986, 0.9993, mDot);
    float moonHalo = pow(mDot, 20.0) * 0.14 + pow(mDot, 150.0) * 0.34;
    col += vec3(0.72, 0.84, 1.0) * moonHalo + vec3(1.25, 1.32, 1.42) * moonDisc;

    if (y > 0.06) {
        vec2 starUv = dir.xz / (y + 0.35) * 85.0;
        vec2 sCell = floor(starUv);
        vec2 sFrac = fract(starUv) - 0.5;
        float rnd = hash21(sCell);
        if (rnd > 0.968) {
            float d = length(sFrac);
            float twinkle = 0.72 + 0.28 * sin(uTime * (2.0 + rnd * 4.0) + rnd * 50.0);
            float star = smoothstep(0.22, 0.0, d) * twinkle * smoothstep(0.06, 0.28, y);
            vec3 sCol = (rnd > 0.985) ? vec3(0.75, 0.88, 1.0) : vec3(1.0, 0.95, 0.84);
            col += sCol * star * 0.90;
        }
    }

    if (y > 0.02) {
        vec2 cUv = dir.xz / (y + 0.16) * 0.65 + vec2(uTime * 0.008, uTime * 0.004);
        float cl = fbm(cUv * 2.2);
        float cloudMask = smoothstep(0.47, 0.78, cl) * smoothstep(0.02, 0.18, y);
        vec3 cloudCol = mix(vec3(0.026, 0.032, 0.050), vec3(0.11, 0.13, 0.19), pow(mDot, 4.0));
        cloudCol += vec3(0.075, 0.052, 0.036) * exp(-y * 4.5);
        col = mix(col, cloudCol, cloudMask * 0.56);
    }

    if (uHdr < 0.5) {
        col = col / (col + vec3(0.8));
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    outColor = vec4(col, 1.0);
}
"""

    // === 2. ШЕЙДЕР МИРА: ПРИОРИТЕТ №1 GGX АСФАЛЬТ С МИКРОРЕЛЬЕФОМ + 6 ФАСАДОВ + ЧИТАЕМЫЕ УКАЗАТЕЛИ ===
    private val worldVS = """#version 300 es
uniform mat4 uVP;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
layout(location = 2) in vec2 aUv;
out vec3 vWorld;
out vec3 vNrm;
out vec2 vUv;
void main() {
    vWorld = aPos;
    vNrm = aNrm;
    vUv = aUv;
    gl_Position = uVP * vec4(aPos, 1.0);
}
"""

    private val worldFS = """#version 300 es
precision highp float;
in vec3 vWorld;
in vec3 vNrm;
in vec2 vUv;

uniform vec3 uCam;
uniform float uTime;
uniform int uMatType;
uniform sampler2D uAlbedo;
uniform sampler2D uAux;
uniform sampler2D uNormalDetail;
uniform float uWetEnabled;
uniform float uMicroDetail;
uniform int uQualityTier;
uniform float uHdr;
uniform float uTunnelFactor;

uniform int uLampCount;
uniform int uNeonCount;
uniform vec3 uLamps[8];
uniform vec3 uLampCols[8];
uniform vec3 uNeonPos[4];
uniform vec3 uNeonCol[4];
uniform vec3 uHeadL;
uniform vec3 uHeadR;
uniform vec3 uHeadDir;
uniform vec3 uTailPos;
uniform float uBrake;
uniform float uReverse;
uniform vec3 uFlamePos;
uniform float uFlameInt;
uniform mat4 uLightVP;
uniform sampler2D uShadowMap;
uniform float uShadowEnabled;
uniform float uShadowTexel;

out vec4 outColor;

float calcShadow(vec3 worldPos, vec3 n) {
    if (uShadowEnabled < 0.5) return 1.0;
    vec4 ls = uLightVP * vec4(worldPos, 1.0);
    vec3 proj = ls.xyz / max(ls.w, 0.0001) * 0.5 + 0.5;
    if (proj.z > 0.999 || proj.x < 0.01 || proj.x > 0.99 || proj.y < 0.01 || proj.y > 0.99) return 1.0;
    vec3 lDir = normalize(vec3(-0.34, 0.78, 0.52));
    float bias = max(0.0024 * (1.0 - max(dot(n, lDir), 0.0)), 0.0008);
    float sum = 0.0;
    for (int dx = -1; dx <= 1; dx++) {
        for (int dy = -1; dy <= 1; dy++) {
            float d = texture(uShadowMap, proj.xy + vec2(float(dx), float(dy)) * uShadowTexel).r;
            sum += (proj.z - bias <= d) ? 1.0 : 0.0;
        }
    }
    float edgeFade = smoothstep(0.01, 0.12, min(min(proj.x, 1.0 - proj.x), min(proj.y, 1.0 - proj.y)));
    return mix(1.0, sum / 9.0, edgeFade);
}

float hash21(vec2 p) {
    p = fract(p * vec2(127.1, 311.7));
    p += dot(p, p + 34.53);
    return fract(p.x * p.y);
}

float ggxDist(float ndh, float rough) {
    float a = max(rough * rough, 0.025);
    float a2 = a * a;
    float d = ndh * ndh * (a2 - 1.0) + 1.0;
    return a2 / (3.14159 * d * d + 0.0001);
}

vec3 decodeFixtureColor(float codeU) {
    if (codeU < 0.15) return vec3(1.0, 0.88, 0.70);   // нейтрально-тёплый фонарь / тоннельный LED
    if (codeU < 0.35) return vec3(0.92, 0.96, 1.0);   // белый катафот / отражатель
    if (codeU < 0.55) return vec3(1.0, 0.58, 0.14);   // янтарный катафот / Tokyo Tower
    if (codeU < 0.75) return vec3(0.75, 0.88, 1.0);   // спокойный холодный белый (никакого кислотного циана!)
    return vec3(1.0, 0.16, 0.14);                     // красный авиационный маячок
}

float headlightBeam(vec3 worldPos, vec3 n, vec3 headPos, vec3 headDir) {
    vec3 toP = worldPos - headPos;
    float dist = length(toP);
    vec3 dir = toP / max(dist, 0.001);
    float dCos = dot(dir, headDir);
    float core = smoothstep(0.91, 0.985, dCos) * 1.48;
    float spill = smoothstep(0.75, 0.93, dCos) * 0.54;
    float att = clamp(1.0 - dist / 94.0, 0.0, 1.0);
    att = att * att;
    return (core + spill) * att * max(dot(n, -dir), 0.0);
}

// Проекция тонкого микрорельефа на бетон, отбойники и каменные фасады без доп. текстурных слотов
vec3 applyConcreteMicroBump(vec3 nIn, vec3 worldPos, float strength) {
    vec2 bUv = (abs(nIn.x) > 0.5) ? worldPos.zy : worldPos.xy;
    vec2 tilt = texture(uNormalDetail, bUv * 0.42).rg * 2.0 - 1.0;
    vec3 tAxis = normalize(cross(vec3(0.0, 1.0, 0.0), nIn) + vec3(0.0001, 0.0, 0.0));
    vec3 bAxis = cross(nIn, tAxis);
    return normalize(nIn + (tAxis * tilt.x + bAxis * tilt.y) * strength);
}

void main() {
    vec3 n = normalize(vNrm);
    if (!gl_FrontFacing) n = -n;
    vec3 viewDir = normalize(uCam - vWorld);
    float camDist = length(vWorld - uCam);

    vec3 baseCol = vec3(0.1);
    vec3 emiCol = vec3(0.0);
    float rough = 0.65;
    float specStr = 0.22;
    float wetness = 0.0;
    float sparkle = 0.0;
    float paintMask = 0.0;

    if (uMatType == 0) {
        // === 1. ВЫСОКОДЕТАЛИЗИРОВАННЫЙ АСФАЛЬТ SHUTOKU (3-УРОВНЕВАЯ ФАКТУРА КАМНЯ + ЕСТЕСТВЕННАЯ ВЛАЖНОСТЬ) ===
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(2.05));

        float maxC = max(max(albTex.r, albTex.g), albTex.b);
        paintMask = smoothstep(0.46, 0.66, maxC);

        // Анти-тайлинг: две несоизмеримые мировые частоты разбивают повторение и однородность
        vec3 macroA = texture(uAux, vWorld.xz * 0.0078).rgb;
        vec3 macroB = texture(uAux, vWorld.xz * 0.025 + vec2(0.41, 0.73)).rgb;

        float toneMod = 0.76 + 0.44 * (macroA.g * 0.62 + macroB.g * 0.38);
        vec3 patchTint = mix(vec3(0.96, 0.99, 1.03), vec3(1.02, 1.00, 0.98), macroB.g);
        baseCol *= mix(patchTint * toneMod, vec3(1.0), paintMask * 0.80);

        // После дождя: локальные лужи у краёв полотна и неоднородные влажные участки по колее
        float curbEdge = 1.0 - smoothstep(0.03, 0.22, min(vUv.x, 1.0 - vUv.x));
        float puddlePatch = smoothstep(0.42, 0.78, macroA.r * 0.65 + macroB.r * 0.35);
        float rawWet = puddlePatch * 0.82 + curbEdge * 0.24 + macroB.g * 0.12 - 0.06;
        wetness = clamp(rawWet, 0.0, 0.92) * uWetEnabled * (1.0 - uTunnelFactor * 0.72) * (1.0 - paintMask * 0.48);

        // Мелкая каменная фактура поверхности (3 масштаба с плавным затуханием вдали — 0% ряби!)
        if (uMicroDetail > 0.5) {
            vec3 nDet1 = texture(uNormalDetail, vWorld.xz * 0.22).rgb;
            vec3 nDet2 = texture(uNormalDetail, vWorld.xz * 0.68 + vec2(0.29, 0.61)).rgb;
            float closeFade = clamp(1.0 - camDist / 38.0, 0.0, 1.0);
            vec3 nDet3 = (uQualityTier >= 3 && closeFade > 0.02)
                ? texture(uNormalDetail, vWorld.xz * 1.75 + vec2(0.13, 0.47)).rgb
                : nDet2;

            vec2 microTilt = (nDet1.rg * 2.0 - 1.0) * 0.45
                + (nDet2.rg * 2.0 - 1.0) * 0.35
                + (nDet3.rg * 2.0 - 1.0) * (0.28 * closeFade);

            // Реальная микрофактура альбедо каменной крошки под фарами и фонарями!
            float gritHeight = nDet2.b * 0.55 + nDet3.b * 0.45;
            float gritMod = mix(1.0, 0.78 + 0.46 * gritHeight, closeFade * (1.0 - paintMask * 0.72));
            baseCol *= gritMod;

            float bumpScale = mix(0.36, 0.045, wetness) * (1.0 - paintMask * 0.45);
            n = normalize(vec3(microTilt.x * bumpScale, 1.0, microTilt.y * bumpScale));

            // Тончайшее поблёскивание минеральных зёрен кварца на сухом асфальте
            float spRaw = smoothstep(0.76, 0.96, nDet3.b) * smoothstep(0.55, 0.90, nDet2.b);
            sparkle = spRaw * closeFade * (1.0 - wetness * 0.80) * (1.0 - paintMask) * (uQualityTier >= 3 ? 0.68 : 0.36);
        }

        float tarMask = smoothstep(0.095, 0.045, maxC) * (1.0 - paintMask);
        baseCol *= mix(1.0, 0.55, wetness);
        float dryRough = mix(0.76, 0.92, macroB.b);
        dryRough = mix(dryRough, 0.28, tarMask * 0.85);
        rough = mix(dryRough, 0.09, wetness);
        specStr = mix(0.24 + tarMask * 0.42, 1.75, wetness);

    } else if (uMatType == 1) {
        // === 2. АРХИТЕКТУРНЫЙ БЕТОН КОЛОНН, БАЛКОНОВ, ЭСТАКАД И МОСТА (ЧИСТЫЙ СЕРЫЙ, БЕЗ КОРИЧНЕВОГО!) ===
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        float hGrad = mix(0.86, 1.06, smoothstep(0.0, 24.0, vWorld.y));
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.90)) * 0.92 * hGrad;
        if (uMicroDetail > 0.5 && camDist < 55.0) {
            n = applyConcreteMicroBump(n, vWorld, 0.14 * (1.0 - camDist / 55.0));
        }
        rough = 0.78;
        specStr = 0.18;

    } else if (uMatType == 2) {
        // === 3. ОТБОЙНИКИ JERSEY: ХОЛОДНЫЙ СБОРНЫЙ ДОРОЖНЫЙ БЕТОН (0% КОРИЧНЕВОГО ОТТЕНКА!) ===
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        // Лёгкая мировая неоднородность износа между секциями вдоль трассы
        float wearMod = 0.90 + 0.20 * texture(uAux, vWorld.xz * 0.03).g;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.85)) * wearMod;
        // Лёгкий прохладный баланс, чтобы тёплые фары/фонари не уводили серый бетон в грязь
        baseCol *= vec3(0.95, 0.99, 1.06);
        if (uMicroDetail > 0.5 && camDist < 48.0) {
            n = applyConcreteMicroBump(n, vWorld, 0.20 * (1.0 - camDist / 48.0));
        }
        rough = 0.80;
        specStr = 0.16;

    } else if (uMatType == 3) {
        // === 4. ТЁМНЫЙ АРХИТЕКТУРНЫЙ МЕТАЛЛ / СТАЛЬ (БЕЗ ПРОВАЛА В ЧЁРНЫЙ!) ===
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        float lum = dot(albTex, vec3(0.333));
        baseCol = vec3(0.085, 0.095, 0.115) * (0.78 + 0.45 * lum);
        float metalFres = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0);
        vec3 metalEnv = mix(vec3(0.032, 0.044, 0.072), vec3(0.115, 0.130, 0.165), metalFres);
        baseCol += metalEnv * (0.45 + 0.55 * metalFres);
        rough = 0.30;
        specStr = 0.88;

    } else if (uMatType == 4) {
        // === 5. ОБЛИЦОВАННЫЕ ПЛИТКОЙ СТЕНЫ ТОННЕЛЕЙ SHUTOKU C1 ===
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.90)) * 0.92;
        rough = 0.42;
        specStr = 0.34;

    } else if (uMatType >= 5 && uMatType <= 12) {
        // === 6. 8 РАЗНЫХ ФАСАДОВ ТОКИО (БЕЗ ЧЁРНЫХ ПРОВАЛОВ И БЕЗ ПОВТОРЯЮЩИХСЯ БЛОКОВ!) ===
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.88));

        // Индивидуальный сид на здание (небольшая вариация оттенка камня/стекла между домами)
        vec2 bldCell = floor(vWorld.xz * 0.045);
        float bldSeed = hash21(bldCell);
        vec3 bldTint = mix(vec3(0.88, 0.92, 1.00), vec3(1.08, 1.04, 0.98), bldSeed);
        baseCol *= bldTint;

        bool isGlassFacade = (uMatType == 5 || uMatType == 8 || uMatType == 12);

        if (abs(n.y) < 0.55) {
            if (!isGlassFacade && uMicroDetail > 0.5 && camDist < 55.0) {
                n = applyConcreteMicroBump(n, vWorld, 0.12 * (1.0 - camDist / 55.0));
            }

            // Пооконная вариация строго в UV-сетке фасада (НЕ режет повёрнутые здания по диагонали!)
            vec2 winGrid = (uMatType == 5 || uMatType == 8) ? vec2(16.0, 16.0)
                : ((uMatType == 10 || uMatType == 11) ? vec2(10.0, 12.0) : vec2(10.0, 14.0));
            vec2 cellId = floor(vUv * winGrid);
            vec2 cellLocal = fract(vUv * winGrid);

            // Мягкий параллакс интерьера за стеклом (ограничен внутри окна — 0% артефактов обрезки!)
            vec3 tAxis = normalize(cross(vec3(0.0, 1.0, 0.0), n) + vec3(0.0001, 0.0, 0.0));
            vec2 pOff = clamp(vec2(dot(viewDir, tAxis), viewDir.y) * 0.010, vec2(-0.008), vec2(0.008));
            vec3 winEmi = texture(uAux, vUv - pOff).rgb;
            vec3 winLin = pow(max(winEmi, vec3(0.0)), vec3(1.85));

            // Нерегулярные офисные/квартирные группы + случайные тёмные этажи
            float officeGroup = floor(cellId.x * 0.45);
            float winRnd = hash21(cellId + vec2(bldSeed * 37.0, bldSeed * 19.0));
            float grpRnd = hash21(vec2(officeGroup + bldSeed * 23.0, cellId.y + bldSeed * 41.0));
            float floorRnd = hash21(vec2(bldSeed * 53.0, cellId.y));
            float techFloorMask = step(0.09, floorRnd);

            // Комбинация групповой и пооконной активности убирает ощущение повторяющейся текстуры!
            float winActive = smoothstep(0.18, 0.44, winRnd * 0.55 + grpRnd * 0.45) * techFloorMask;
            float brightness = 0.48 + 0.62 * hash21(cellId * 1.7 + vec2(bldSeed * 11.0));

            // Мягкая естественная цветовая температура комнат (без кислотно-жёлтых квадратов)
            vec3 tempShift = mix(vec3(1.03, 0.97, 0.89), vec3(0.84, 0.96, 1.12), fract(bldSeed * 7.3 + grpRnd * 0.55));
            float viewFade = 0.72 + 0.28 * max(dot(n, viewDir), 0.0);
            float facadeBoost = isGlassFacade ? 0.96 : 0.86;
            float groundBoost = (vWorld.y < 6.5) ? 1.22 : 1.0;
            emiCol = winLin * tempShift * winActive * brightness * viewFade * facadeBoost * groundBoost;

            // Реалистичное отражение ночного неба и городского горизонта в тёмных стёклах (НЕТ чёрных дыр!)
            vec3 refl = reflect(-viewDir, n);
            float ry = clamp(refl.y, -0.2, 1.0);
            float fres = pow(1.0 - max(dot(n, viewDir), 0.0), 2.4);
            vec3 glassSky = mix(vec3(0.055, 0.068, 0.098), vec3(0.018, 0.032, 0.068), clamp(ry, 0.0, 1.0));
            float horBand = exp(-abs(ry - 0.04) * 10.0);
            glassSky += vec3(0.095, 0.072, 0.058) * horBand * (0.5 + 0.5 * sin(vWorld.x * 0.04 + vWorld.z * 0.04));

            if (isGlassFacade) {
                baseCol = mix(baseCol, glassSky, 0.58 + 0.28 * fres);
                // Лёгкий отражённый силуэт неба даже в глубокой тени
                emiCol += glassSky * (0.20 + 0.35 * fres) * (1.0 - min(1.0, dot(winLin, vec3(1.0))));
                rough = 0.16;
                specStr = 1.15;
            } else {
                baseCol = mix(baseCol, glassSky, 0.26 * fres);
                rough = 0.58;
                specStr = 0.34;
            }
        } else {
            // Кровля и наклонные стеклянные короны
            float fres = pow(1.0 - max(dot(n, viewDir), 0.0), 2.6);
            if (n.y < 0.96 && isGlassFacade) {
                baseCol = mix(vec3(0.028, 0.044, 0.078), vec3(0.10, 0.12, 0.16), fres);
                rough = 0.15;
                specStr = 1.05;
            } else {
                baseCol = vec3(0.068, 0.074, 0.084);
                rough = 0.80;
                specStr = 0.12;
            }
        }

    } else if (uMatType == 13) {
        // НЕОНОВЫЕ ВЫВЕСКИ (читаемый текст + контролируемый bloom без пересвета)
        vec3 signTex = texture(uAlbedo, vUv).rgb;
        vec3 linSign = pow(max(signTex, vec3(0.0)), vec3(1.78));
        baseCol = linSign * 0.28;
        emiCol = linSign * 1.38;
        rough = 0.35;
        specStr = 0.20;

    } else if (uMatType == 14) {
        // ЗЕЛЁНЫЕ ДОРОЖНЫЕ УКАЗАТЕЛИ И ЗНАКИ SHUTOKU (чётко читаются, не засвечиваются!)
        vec3 signTex = texture(uAlbedo, vUv).rgb;
        vec3 linSign = pow(max(signTex, vec3(0.0)), vec3(1.88));
        baseCol = linSign * 0.50;
        emiCol = linSign * 0.24;
        rough = 0.46;
        specStr = 0.14;

    } else if (uMatType == 15) {
        // ЛАМПЫ ФОНАРЕЙ, ТОННЕЛЬНЫЕ LED, КАТАФОТЫ
        vec3 fc = decodeFixtureColor(vUv.x);
        baseCol = fc * 0.28;
        emiCol = fc * 2.05;

    } else if (uMatType == 16) {
        // МИГАЮЩИЕ АВИАЦИОННЫЕ МАЯЧКИ
        float pulse = 0.25 + 0.75 * pow(0.5 + 0.5 * sin(uTime * 3.1 + vWorld.x * 0.07 + vWorld.z * 0.05), 4.0);
        baseCol = vec3(0.3, 0.02, 0.02);
        emiCol = vec3(2.4, 0.10, 0.06) * pulse;

    } else if (uMatType == 17) {
        // ЯПОНСКИЙ ТРОТУАР ИЗ ПЛИТКИ + ТАКТИЛЬНАЯ ЖЁЛТАЯ ПОЛОСА + ЛЁГКАЯ ВЛАЖНОСТЬ
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.90));
        float swWet = clamp(texture(uAux, vWorld.xz * 0.015).r - 0.35, 0.0, 0.65) * uWetEnabled;
        baseCol *= mix(1.0, 0.72, swWet);
        rough = mix(0.76, 0.22, swWet);
        specStr = mix(0.18, 0.85, swWet);

    } else if (uMatType == 18) {
        // ТЕКСТУРИРОВАННЫЕ ВИТРИНЫ KONBINI / РАМЕННЫХ И РОЛЬСТАВНИ ГАРАЖЕЙ
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.80));
        float lum = dot(albTex, vec3(0.299, 0.587, 0.114));
        float glowMask = smoothstep(0.48, 0.82, lum);
        emiCol = baseCol * glowMask * 0.92;
        rough = mix(0.45, 0.16, glowMask);
        specStr = mix(0.35, 0.85, glowMask);

    } else if (uMatType == 19) {
        // НОЧНАЯ ЛИСТВА ЯПОНСКИХ УЛИЧНЫХ ДЕРЕВЬЕВ
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.85)) * 1.15;
        rough = 0.88;
        specStr = 0.08;

    } else if (uMatType == 20) {
        // ПОТЁРТАЯ ЖЁЛТО-ЧЁРНАЯ РАЗМЕТКА ПОВОРОТОВ НА ОБОЧИНЕ
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.95));
        float chWet = clamp(texture(uAux, vWorld.xz * 0.012).r - 0.40, 0.0, 0.60) * uWetEnabled;
        rough = mix(0.72, 0.20, chWet);
        specStr = mix(0.24, 0.95, chWet);
    }

    float shadowFac = calcShadow(vWorld, n);
    float openSky = 1.0 - uTunnelFactor * 0.70;
    float hemi = 0.5 + 0.5 * n.y;
    vec3 amb = mix(vec3(0.036, 0.042, 0.058), vec3(0.078, 0.096, 0.148), hemi) * openSky;
    amb *= mix(0.58, 1.0, shadowFac);
    amb += vec3(0.046, 0.042, 0.036) * uTunnelFactor;
    vec3 moon = normalize(vec3(-0.34, 0.78, 0.52));
    float dif = max(dot(n, moon), 0.0) * 0.34 * openSky * shadowFac;
    vec3 light = amb + vec3(0.72, 0.84, 1.0) * dif;
    vec3 specTotal = vec3(0.0);

    float ndv = max(dot(n, viewDir), 0.001);
    float roadFres = 0.03 + 0.97 * pow(1.0 - ndv, 4.0);

    // 4 / 6 / 8 ближайших фонарей магистрали и тоннельных LED (с плавным радиальным затуханием — 0% скачков света!)
    for (int i = 0; i < 8; i++) {
        if (i >= uLampCount) break;
        vec3 toL = uLamps[i] - vWorld;
        float d2 = dot(toL, toL);
        float dist = sqrt(max(d2, 0.01));
        float radialFade = smoothstep(74.0, 26.0, dist);
        if (radialFade <= 0.001) continue;
        float att = radialFade / (1.0 + d2 * 0.0056);
        vec3 lDir = toL / dist;
        float ndl = max(dot(n, lDir), 0.0);
        vec3 lCol = uLampCols[i];
        light += lCol * ndl * att * 1.15;

        if (ndl > 0.0) {
            vec3 hDir = normalize(lDir + viewDir);
            float ndh = max(dot(n, hDir), 0.0);
            float dTerm = ggxDist(ndh, rough);
            specTotal += lCol * dTerm * ndl * att * specStr * (uMatType == 0 ? (0.24 + 0.76 * roadFres) : 0.22);

            if (uMatType == 0 && wetness > 0.08) {
                vec3 hWet = normalize(lDir + viewDir * vec3(1.0, 0.28, 1.0));
                float streak = pow(max(dot(n, hWet), 0.0), 68.0);
                specTotal += lCol * streak * att * wetness * (0.58 + 0.45 * roadFres);
            }
            if (sparkle > 0.01) {
                specTotal += lCol * pow(ndh, 14.0) * att * sparkle * 1.10;
            }
        }
    }

    // 0 / 2 / 4 ближайших неоновых вывески (с плавным затуханием — без случайных цветных пятен на дороге!)
    for (int i = 0; i < 4; i++) {
        if (i >= uNeonCount) break;
        vec3 toN = uNeonPos[i] - vWorld;
        float d2 = dot(toN, toN);
        float dist = sqrt(max(d2, 0.01));
        float nFade = smoothstep(52.0, 18.0, dist);
        if (nFade <= 0.001) continue;
        float att = nFade / (1.0 + d2 * 0.0068);
        vec3 nDir = toN / dist;
        float ndl = max(dot(n, nDir), 0.0);
        light += uNeonCol[i] * ndl * att * 0.18;
        if (uMatType == 0 && wetness > 0.10) {
            vec3 hN = normalize(nDir + viewDir * vec3(1.0, 0.30, 1.0));
            float spN = pow(max(dot(n, hN), 0.0), 48.0);
            specTotal += uNeonCol[i] * spN * att * wetness * (0.65 + 0.55 * roadFres);
        }
    }

    if (uMatType == 0 && wetness > 0.08) {
        vec3 rDir = reflect(-viewDir, n);
        float az = atan(rDir.z, rDir.x + 0.0001);
        float cityMask = smoothstep(0.24, 0.04, abs(rDir.y));
        float winBand = pow(0.5 + 0.5 * sin(az * 28.0 + vWorld.x * 0.05), 3.0) *
                        pow(0.5 + 0.5 * sin(vWorld.z * 0.09 + rDir.y * 26.0), 2.0);
        vec3 streetRefl = mix(vec3(0.015, 0.022, 0.036), vec3(0.052, 0.060, 0.076), roadFres);
        vec3 warmShopRefl = mix(vec3(0.32, 0.24, 0.14), vec3(0.18, 0.24, 0.32), 0.5 + 0.5 * sin(az * 7.0));
        streetRefl += warmShopRefl * cityMask * winBand * 0.42 * shadowFac;
        specTotal += streetRefl * openSky * wetness * (0.20 + 0.80 * roadFres);
    }

    // Две передние ксеноновые фары Silvia S15 + световозврат разметки + каменное зерно асфальта
    float headSum = headlightBeam(vWorld, n, uHeadL, uHeadDir) + headlightBeam(vWorld, n, uHeadR, uHeadDir);
    float retroBoost = (uMatType == 0) ? (1.0 + paintMask * 0.72) : 1.0;
    light += headSum * vec3(0.95, 0.98, 1.0) * 2.45 * retroBoost;
    if (uMatType == 0 && headSum > 0.01) {
        specTotal += vec3(0.92, 0.96, 1.0) * headSum * (wetness * 0.22 + sparkle * 0.95);
    }

    // Задние фонари, стоп-сигналы и свет заднего хода
    vec3 toT = uTailPos - vWorld;
    float dt2 = dot(toT, toT);
    float tailAtt = 1.0 / (1.0 + dt2 * 0.14);
    float tailBoost = mix(0.82, 2.30, uBrake);
    vec3 tailCol = mix(vec3(1.0, 0.045, 0.025), vec3(0.95, 0.92, 0.86), uReverse * 0.75);
    vec3 tailDir = toT * inversesqrt(max(dt2, 0.01));
    light += tailCol * max(dot(n, tailDir), 0.0) * tailAtt * tailBoost;
    if (uMatType == 0 && wetness > 0.08) {
        vec3 hT = normalize(tailDir + viewDir);
        float spT = pow(max(dot(n, hT), 0.0), 40.0);
        specTotal += tailCol * spT * tailAtt * tailBoost * wetness * 1.18;
    }

    if (uFlameInt > 0.02) {
        vec3 toF = uFlamePos - vWorld;
        float df2 = dot(toF, toF);
        float fAtt = 1.0 / (1.0 + df2 * 0.32);
        vec3 fDir = toF * inversesqrt(max(df2, 0.01));
        vec3 blueCol = vec3(0.16, 0.56, 1.0);
        light += blueCol * max(dot(n, fDir), 0.0) * fAtt * uFlameInt * 2.2;
        if (uMatType == 0 && wetness > 0.08) {
            vec3 hF = normalize(fDir + viewDir);
            specTotal += blueCol * pow(max(dot(n, hF), 0.0), 34.0) * fAtt * uFlameInt * wetness * 1.85;
        }
    }

    vec3 col = baseCol * light + specTotal + emiCol;
    if (uMatType == 14) {
        // Жёсткий потолок яркости для зелёных дорожных указателей
        col = min(col, vec3(0.74));
    }

    // Воздушная перспектива с учётом высоты (силуэты дальних небоскрёбов чётко разделены по глубине!)
    vec3 horizonFog = vec3(0.022, 0.030, 0.048);
    float heightAtt = exp(-max(vWorld.y, 0.0) * 0.0055);
    float fogDensity = mix(0.0020, 0.0038, heightAtt);
    float f = 1.0 - exp(-camDist * fogDensity);
    col = mix(col, horizonFog, clamp(f, 0.0, 0.92));

    if (uHdr < 0.5) {
        col = col / (col + vec3(0.8));
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    outColor = vec4(col, 1.0);
}
"""

    // === 3. ШЕЙДЕР NISSAN SILVIA S15 (ДВУХСЛОЙНЫЙ GGX МЕТАЛЛИК + CLEARCOAT + MICRO-FLAKE + TOKYO NIGHT IBL) ===
    private val modelVS = """#version 300 es
uniform mat4 uVP;
uniform mat4 uModel;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
layout(location = 2) in vec2 aUv;
out vec3 vWorld;
out vec3 vNrm;
out vec2 vUv;
void main() {
    vec4 w = uModel * vec4(aPos, 1.0);
    vWorld = w.xyz;
    vNrm = mat3(uModel) * aNrm;
    vUv = aUv;
    gl_Position = uVP * w;
}
"""

    private val modelFS = """#version 300 es
precision highp float;
in vec3 vWorld;
in vec3 vNrm;
in vec2 vUv;

uniform sampler2D uTex;
uniform float uHasTex;
uniform float uIgnoreTexAlpha;
uniform int uAlphaMode;
uniform float uAlphaCutoff;
uniform vec3 uBaseColor;
uniform float uOpacity;
uniform float uMetallic;
uniform float uRoughness;
uniform float uClearcoat;
uniform vec3 uEmissive;
uniform float uUnlitNightMix;
uniform vec3 uFlamePos;
uniform float uFlameInt;
uniform mat4 uLightVP;
uniform sampler2D uShadowMap;
uniform float uShadowEnabled;
uniform float uShadowTexel;
uniform float uHdr;

uniform vec3 uCam;
uniform int uLampCount;
uniform int uNeonCount;
uniform int uQualityTier;
uniform float uTunnelFactor;
uniform vec3 uLamps[8];
uniform vec3 uLampCols[8];
uniform vec3 uNeonPos[4];
uniform vec3 uNeonCol[4];

out vec4 outColor;

float hash31(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

float ggxD(float ndh, float rough) {
    float a = max(rough * rough, 0.012);
    float a2 = a * a;
    float d = ndh * ndh * (a2 - 1.0) + 1.0;
    return a2 / (3.14159 * d * d + 0.0001);
}

// Многослойная карта окружения ночного Токио (отражения на кузове, стёклах, дисках и суппортах)
vec3 sampleTokyoIBL(vec3 refl, vec3 worldPos, int tier, float tunnelFac) {
    float ry = refl.y;
    vec3 skyZen = vec3(0.012, 0.024, 0.062);
    vec3 skyHor = vec3(0.075, 0.078, 0.105);
    // Тёплый отсвет освещённого асфальта снизу (убирает плоскую чёрную тень на порогах и бамперах!)
    vec3 roadBounce = vec3(0.055, 0.046, 0.038);
    vec3 env = (ry >= 0.0)
        ? mix(skyHor, skyZen, pow(ry, 0.44))
        : mix(skyHor * 0.60, roadBounce, clamp(-ry * 2.8, 0.0, 1.0));

    if (tier == 0) return env;

    // 1. Силуэт ночного мегаполиса и многоцветные кластеры окон на бортах Silvia
    float az = atan(refl.z, refl.x + 0.0001);
    float skylineH = 0.09 + 0.07 * sin(az * 7.0) + 0.05 * cos(az * 17.0 + 1.3);
    float inSkyline = smoothstep(skylineH + 0.04, skylineH - 0.02, ry) * smoothstep(-0.04, 0.02, ry);
    float winGrid = pow(0.5 + 0.5 * sin(az * 58.0 + worldPos.x * 0.045), 4.0) *
                    pow(0.5 + 0.5 * sin(ry * 105.0), 2.0);
    vec3 cityWinCol = mix(vec3(0.96, 0.74, 0.40), vec3(0.64, 0.86, 1.0), 0.5 + 0.5 * sin(az * 11.0));
    env += cityWinCol * inSkyline * (0.16 + 0.55 * winGrid) * (1.0 - tunnelFac * 0.82);

    // 2. Чёткие скользящие полосы фонарей магистрали и тоннельных LED на капоте, крыше и стёклах
    float overhead = smoothstep(0.24, 0.92, ry);
    float lampFreq = mix(0.11, 0.28, tunnelFac);
    float s1 = pow(0.5 + 0.5 * sin((worldPos.x * lampFreq + worldPos.z * lampFreq) + refl.x * 2.5), 16.0);
    float s2 = pow(0.5 + 0.5 * cos((worldPos.z * lampFreq * 0.82 - worldPos.x * lampFreq * 0.82) + refl.z * 2.3), 18.0);
    float stripStrength = (tier >= 3) ? 1.05 : 0.68;
    env += vec3(1.0, 0.84, 0.54) * overhead * (s1 + s2 * 0.58) * stripStrength;

    if (tier >= 2) {
        float sideBand = exp(-abs(ry - 0.09) * 18.0);
        float accent = pow(0.5 + 0.5 * sin(az * 10.0 + worldPos.z * 0.034), 6.0);
        vec3 sideCol = mix(vec3(0.86, 0.68, 0.42), vec3(0.58, 0.72, 0.92), 0.5 + 0.5 * cos(az * 5.0));
        env += sideCol * sideBand * accent * (tier >= 3 ? 0.34 : 0.22) * (1.0 - tunnelFac * 0.72);
    }
    return env;
}

float calcModelShadow(vec3 worldPos, vec3 n) {
    if (uShadowEnabled < 0.5) return 1.0;
    vec4 ls = uLightVP * vec4(worldPos, 1.0);
    vec3 proj = ls.xyz / max(ls.w, 0.0001) * 0.5 + 0.5;
    if (proj.z > 0.999 || proj.x < 0.01 || proj.x > 0.99 || proj.y < 0.01 || proj.y > 0.99) return 1.0;
    vec3 lDir = normalize(vec3(-0.34, 0.78, 0.52));
    float bias = max(0.0032 * (1.0 - max(dot(n, lDir), 0.0)), 0.0012);
    float sum = 0.0;
    for (int dx = -1; dx <= 1; dx++) {
        for (int dy = -1; dy <= 1; dy++) {
            float d = texture(uShadowMap, proj.xy + vec2(float(dx), float(dy)) * uShadowTexel).r;
            sum += (proj.z - bias <= d) ? 1.0 : 0.0;
        }
    }
    return sum / 9.0;
}

void main() {
    vec3 n = normalize(vNrm);
    if (!gl_FrontFacing) n = -n;
    vec3 viewDir = normalize(uCam - vWorld);

    vec4 tex = (uHasTex > 0.5) ? texture(uTex, vUv) : vec4(1.0);
    float alpha = (uIgnoreTexAlpha > 0.5) ? uOpacity : (tex.a * uOpacity);
    if (uAlphaMode == 1 && alpha < uAlphaCutoff) discard;

    vec3 albedo = uBaseColor * pow(max(tex.rgb, vec3(0.0)), vec3(1.90));
    float rough = clamp(uRoughness, 0.035, 0.95);
    float ndv = max(dot(n, viewDir), 0.001);

    // Глубокий оттенок автомобильного металлика под скользящим углом (flop effect)
    if (uClearcoat > 0.8 && uMetallic > 0.3 && uMetallic < 0.7) {
        albedo *= mix(0.76, 1.08, pow(ndv, 0.65));
    }

    vec3 f0 = mix(vec3(0.04), albedo, uMetallic);
    float fresPow = pow(1.0 - ndv, 4.4);
    vec3 fresnel = f0 + (vec3(1.0) - f0) * fresPow;

    // Мягкий ночной эмбиент с тёплым отсветом от дороги снизу (сохраняет 3D-объём в тенях!)
    float openSky = 1.0 - uTunnelFactor * 0.65;
    float hemi = 0.5 + 0.5 * n.y;
    float carShadow = calcModelShadow(vWorld, n);
    vec3 amb = mix(vec3(0.060, 0.058, 0.062), vec3(0.135, 0.160, 0.230), hemi) * openSky;
    amb *= mix(0.68, 1.0, carShadow);
    amb += vec3(0.068, 0.058, 0.046) * uTunnelFactor;
    vec3 moon = normalize(vec3(-0.34, 0.78, 0.52));
    float dif = max(dot(n, moon), 0.0) * 0.38 * openSky * carShadow;
    vec3 diffLight = amb + vec3(0.74, 0.85, 1.0) * dif;
    vec3 specTotal = vec3(0.0);

    // ULTRA-эксклюзивное микрозерно краски металлик (metallic flake)
    float flake = 0.0;
    if (uQualityTier >= 3 && uClearcoat > 0.7 && uMetallic > 0.25 && uMetallic < 0.75) {
        float fl = hash31(floor(vWorld * 140.0));
        flake = step(0.82, fl) * (fl - 0.82) * 2.2;
    }

    // Двухслойное отражение окружения Токио (базовый металл + оптически чистый лак Clearcoat)
    vec3 refl = reflect(-viewDir, n);
    vec3 envCol = sampleTokyoIBL(refl, vWorld, uQualityTier, uTunnelFactor);
    float envRoughAtt = 1.0 - rough * 0.72;
    specTotal += envCol * fresnel * envRoughAtt * (0.72 + 1.05 * uMetallic);

    if (uClearcoat > 0.05) {
        float ccFres = 0.045 + 0.955 * pow(1.0 - ndv, 4.8);
        float ccGain = (uQualityTier >= 3) ? 1.68 : 1.32;
        specTotal += envCol * ccFres * uClearcoat * ccGain;
    }

    // 4 / 6 / 8 ближайших фонарей магистрали и тоннельных LED
    for (int i = 0; i < 8; i++) {
        if (i >= uLampCount) break;
        vec3 toL = uLamps[i] - vWorld;
        float d2 = dot(toL, toL);
        float lDist = sqrt(max(d2, 0.01));
        float att = smoothstep(74.0, 26.0, lDist) / (1.0 + d2 * 0.0046);
        vec3 lDir = toL / lDist;
        float ndl = max(dot(n, lDir), 0.0);
        vec3 lCol = uLampCols[i];
        diffLight += lCol * ndl * att * 1.28;

        if (ndl > 0.0) {
            vec3 hDir = normalize(lDir + viewDir);
            float ndh = max(dot(n, hDir), 0.0);
            float dTerm = ggxD(ndh, rough);
            specTotal += lCol * fresnel * dTerm * ndl * att * (0.30 + flake * 0.45);

            if (uClearcoat > 0.05) {
                float dCc = ggxD(ndh, 0.052);
                specTotal += lCol * dCc * ndl * att * uClearcoat * 0.16;
            }
        }
    }

    // 0 / 2 / 4 ближайших неоновых вывески (живые цветные рефлексы на кузове, стёклах и дисках)
    for (int i = 0; i < 4; i++) {
        if (i >= uNeonCount) break;
        vec3 toN = uNeonPos[i] - vWorld;
        float d2 = dot(toN, toN);
        float nDist = sqrt(max(d2, 0.01));
        float att = smoothstep(52.0, 18.0, nDist) / (1.0 + d2 * 0.0028);
        vec3 nDir = toN / nDist;
        float ndl = max(dot(n, nDir), 0.0);
        diffLight += uNeonCol[i] * ndl * att * 0.46;
        if (ndl > 0.0) {
            vec3 hN = normalize(nDir + viewDir);
            float dN = ggxD(max(dot(n, hN), 0.0), max(rough, 0.12));
            specTotal += uNeonCol[i] * (fresnel + vec3(0.10 * uClearcoat)) * dN * ndl * att * 0.25;
        }
    }

    // Аккуратная контровая подсветка силуэта кузова в темноте (rim light)
    float rim = pow(1.0 - ndv, 3.2) * max(0.0, n.y * 0.5 + 0.5) * openSky;
    specTotal += vec3(0.14, 0.18, 0.26) * rim * (0.35 + 0.65 * uClearcoat);

    if (uFlameInt > 0.02 && uUnlitNightMix < 0.5) {
        vec3 toF = uFlamePos - vWorld;
        float df2 = dot(toF, toF);
        float fAtt = 1.0 / (1.0 + df2 * 0.85);
        vec3 fDir = toF * inversesqrt(max(df2, 0.01));
        float ndf = max(dot(n, fDir), 0.0);
        vec3 fCol = vec3(0.18, 0.58, 1.0);
        diffLight += fCol * ndf * fAtt * uFlameInt * 1.65;
        if (ndf > 0.0) {
            vec3 hF = normalize(fDir + viewDir);
            specTotal += fCol * (fresnel + vec3(0.10 * uClearcoat)) * ggxD(max(dot(n, hF), 0.0), max(rough, 0.14)) * ndf * fAtt * uFlameInt * 0.35;
        }
    }

    vec3 col;
    if (uUnlitNightMix > 0.5) {
        // Сохраняем выразительность 1K текстуры Japanese Tavern в ночной атмосфере Токио
        vec3 rawLin = pow(max(tex.rgb, vec3(0.0)), vec3(1.55));
        float warmLuma = max(0.0, (tex.r * 0.62 + tex.g * 0.38) - tex.b * 0.68);
        float brightShop = smoothstep(0.36, 0.80, max(tex.r, tex.g)) * smoothstep(0.05, 0.28, warmLuma);
        vec3 nightBase = rawLin * (vec3(0.34, 0.38, 0.48) * openSky + diffLight * 1.05);
        vec3 warmWindowGlow = rawLin * vec3(1.24, 0.96, 0.64) * brightShop * 0.92;
        col = nightBase + specTotal * 0.24 + warmWindowGlow + uEmissive;
    } else {
        vec3 diffusePart = albedo * (1.0 - uMetallic * 0.68) * diffLight;
        col = diffusePart + specTotal + uEmissive;
    }

    vec3 horizonFog = vec3(0.022, 0.030, 0.048);
    float fogD = length(vWorld - uCam);
    float f = 1.0 - exp(-fogD * 0.0036);
    col = mix(col, horizonFog, clamp(f, 0.0, 1.0));

    if (uHdr < 0.5) {
        col = col / (col + vec3(0.8));
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    float finalAlpha = (uAlphaMode == 2) ? clamp(alpha + fresPow * 0.48, 0.18, 0.94) : 1.0;
    outColor = vec4(col, finalAlpha);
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
        glReady = false
        try {
        GLES30.glClearColor(0.015f, 0.020f, 0.034f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        // 1. Небо
        skyProg = linkProgram(skyVS, skyFS)
        uSkyFwd = GLES30.glGetUniformLocation(skyProg, "uFwd")
        uSkyRight = GLES30.glGetUniformLocation(skyProg, "uRight")
        uSkyUp = GLES30.glGetUniformLocation(skyProg, "uUp")
        uSkyTanFov = GLES30.glGetUniformLocation(skyProg, "uTanFov")
        uSkyAspect = GLES30.glGetUniformLocation(skyProg, "uAspect")
        uSkyTime = GLES30.glGetUniformLocation(skyProg, "uTime")
        uSkyHdr = GLES30.glGetUniformLocation(skyProg, "uHdr")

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

        // 2. Город и асфальт
        worldProg = linkProgram(worldVS, worldFS)
        wVP = GLES30.glGetUniformLocation(worldProg, "uVP")
        wCam = GLES30.glGetUniformLocation(worldProg, "uCam")
        wTime = GLES30.glGetUniformLocation(worldProg, "uTime")
        wMatType = GLES30.glGetUniformLocation(worldProg, "uMatType")
        wAlbedo = GLES30.glGetUniformLocation(worldProg, "uAlbedo")
        wAux = GLES30.glGetUniformLocation(worldProg, "uAux")
        wNormalDetail = GLES30.glGetUniformLocation(worldProg, "uNormalDetail")
        wWetEnabled = GLES30.glGetUniformLocation(worldProg, "uWetEnabled")
        wMicroDetail = GLES30.glGetUniformLocation(worldProg, "uMicroDetail")
        wQualityTier = GLES30.glGetUniformLocation(worldProg, "uQualityTier")
        wHdr = GLES30.glGetUniformLocation(worldProg, "uHdr")
        wTunnelFactor = GLES30.glGetUniformLocation(worldProg, "uTunnelFactor")
        wLampCount = GLES30.glGetUniformLocation(worldProg, "uLampCount")
        wNeonCount = GLES30.glGetUniformLocation(worldProg, "uNeonCount")
        wLamps = GLES30.glGetUniformLocation(worldProg, "uLamps")
        wLampCols = GLES30.glGetUniformLocation(worldProg, "uLampCols")
        wNeonPos = GLES30.glGetUniformLocation(worldProg, "uNeonPos")
        wNeonCol = GLES30.glGetUniformLocation(worldProg, "uNeonCol")
        wHeadL = GLES30.glGetUniformLocation(worldProg, "uHeadL")
        wHeadR = GLES30.glGetUniformLocation(worldProg, "uHeadR")
        wHeadDir = GLES30.glGetUniformLocation(worldProg, "uHeadDir")
        wTailPos = GLES30.glGetUniformLocation(worldProg, "uTailPos")
        wBrake = GLES30.glGetUniformLocation(worldProg, "uBrake")
        wReverse = GLES30.glGetUniformLocation(worldProg, "uReverse")
        wFlamePos = GLES30.glGetUniformLocation(worldProg, "uFlamePos")
        wFlameInt = GLES30.glGetUniformLocation(worldProg, "uFlameInt")
        wLightVP = GLES30.glGetUniformLocation(worldProg, "uLightVP")
        wShadowMap = GLES30.glGetUniformLocation(worldProg, "uShadowMap")
        wShadowEnabled = GLES30.glGetUniformLocation(worldProg, "uShadowEnabled")
        wShadowTexel = GLES30.glGetUniformLocation(worldProg, "uShadowTexel")

        // 3. Nissan Silvia S15
        modelProg = linkProgram(modelVS, modelFS)
        mVP = GLES30.glGetUniformLocation(modelProg, "uVP")
        mModel = GLES30.glGetUniformLocation(modelProg, "uModel")
        mCam = GLES30.glGetUniformLocation(modelProg, "uCam")
        mLampCount = GLES30.glGetUniformLocation(modelProg, "uLampCount")
        mNeonCount = GLES30.glGetUniformLocation(modelProg, "uNeonCount")
        mQualityTier = GLES30.glGetUniformLocation(modelProg, "uQualityTier")
        mTunnelFactor = GLES30.glGetUniformLocation(modelProg, "uTunnelFactor")
        mLamps = GLES30.glGetUniformLocation(modelProg, "uLamps")
        mLampCols = GLES30.glGetUniformLocation(modelProg, "uLampCols")
        mNeonPos = GLES30.glGetUniformLocation(modelProg, "uNeonPos")
        mNeonCol = GLES30.glGetUniformLocation(modelProg, "uNeonCol")
        mTex = GLES30.glGetUniformLocation(modelProg, "uTex")
        mHasTex = GLES30.glGetUniformLocation(modelProg, "uHasTex")
        mIgnoreTexAlpha = GLES30.glGetUniformLocation(modelProg, "uIgnoreTexAlpha")
        mAlphaMode = GLES30.glGetUniformLocation(modelProg, "uAlphaMode")
        mAlphaCutoff = GLES30.glGetUniformLocation(modelProg, "uAlphaCutoff")
        mBaseColor = GLES30.glGetUniformLocation(modelProg, "uBaseColor")
        mOpacity = GLES30.glGetUniformLocation(modelProg, "uOpacity")
        mMetallic = GLES30.glGetUniformLocation(modelProg, "uMetallic")
        mRoughness = GLES30.glGetUniformLocation(modelProg, "uRoughness")
        mClearcoat = GLES30.glGetUniformLocation(modelProg, "uClearcoat")
        mEmissive = GLES30.glGetUniformLocation(modelProg, "uEmissive")
        mUnlitNightMix = GLES30.glGetUniformLocation(modelProg, "uUnlitNightMix")
        mFlamePos = GLES30.glGetUniformLocation(modelProg, "uFlamePos")
        mFlameInt = GLES30.glGetUniformLocation(modelProg, "uFlameInt")
        mLightVP = GLES30.glGetUniformLocation(modelProg, "uLightVP")
        mShadowMap = GLES30.glGetUniformLocation(modelProg, "uShadowMap")
        mShadowEnabled = GLES30.glGetUniformLocation(modelProg, "uShadowEnabled")
        mShadowTexel = GLES30.glGetUniformLocation(modelProg, "uShadowTexel")
        mHdr = GLES30.glGetUniformLocation(modelProg, "uHdr")

        shadowMapper.init(::linkProgram)
        postProcessor.init(::linkProgram)
        driftEffects.init(::linkProgram)
        sparksEffect.init(::linkProgram)
        exhaustFlame.init(::linkProgram)

        texManager.init()
        val initQ = GraphicsSettings.quality
        cityTextures = CityTextures(texManager, initQ.texResolutionTier, initQ.shadowTexSize)
        activeTexTier = initQ.texResolutionTier
        activeShadowSize = initQ.shadowTexSize

        cityWorld?.release()
        cityWorld = CityBuilder.build(track)

        carAssembly?.release()
        carAssembly = try {
            loadError = null
            CarAssembly.load(context.assets, texManager).also { assembly ->
                car.applyWheelMounts(assembly.wheelMounts)
            }
        } catch (t: Throwable) {
            loadError = "GLB ERROR: ${t.message}"
            null
        }

        pendingLandmarkLoad = true
        frameCounter = 0
        glReady = true

        sound.start()
        startNs = System.nanoTime()
        last = startNs
        } catch (t: Throwable) {
            glReady = false
            val msg = "INIT ERROR: ${t.javaClass.simpleName}: ${t.message}"
            loadError = msg
            hud = msg
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceW = max(1, width)
        surfaceH = max(1, height)
        GLES30.glViewport(0, 0, surfaceW, surfaceH)
        aspect = surfaceW.toFloat() / surfaceH.toFloat()
        postProcessor.resize(surfaceW, surfaceH, GraphicsSettings.quality.bloomHalfRes)
    }

    private fun fmt(t: Float): String {
        val m = (t / 60f).toInt()
        val s = t - m * 60f
        return String.format(Locale.US, "%d:%04.1f", m, s)
    }

    private fun selectNearestLights(
        source: List<WorldPointLight>,
        count: Int,
        outPos: FloatArray,
        outCol: FloatArray
    ) {
        if (count <= 0 || source.isEmpty()) return
        for (k in 0 until count) {
            pickIdx[k] = -1
            pickDist[k] = Float.MAX_VALUE
        }
        val px = car.x; val pz = car.z
        for (i in 0 until source.size) {
            val l = source[i]
            val dx = l.x - px; val dz = l.z - pz
            val d2 = dx * dx + dz * dz
            if (d2 >= pickDist[count - 1]) continue
            var slot = count - 1
            while (slot > 0 && d2 < pickDist[slot - 1]) {
                pickDist[slot] = pickDist[slot - 1]
                pickIdx[slot] = pickIdx[slot - 1]
                slot--
            }
            pickDist[slot] = d2
            pickIdx[slot] = i
        }
        for (k in 0 until count) {
            val idx = if (pickIdx[k] >= 0) pickIdx[k] else 0
            val l = source[idx]
            outPos[k * 3] = l.x; outPos[k * 3 + 1] = l.y; outPos[k * 3 + 2] = l.z
            outCol[k * 3] = l.r; outCol[k * 3 + 1] = l.g; outCol[k * 3 + 2] = l.b
        }
    }

    private fun updateNearestLights(quality: QualityLevel) {
        val world = cityWorld ?: return
        selectNearestLights(world.streetLamps, quality.activeLamps, lampPosBuf, lampColBuf)
        selectNearestLights(world.neonLights, quality.activeNeons, neonPosBuf, neonColBuf)
    }

    private fun bindWorldMaterial(matType: WorldMaterialType, ct: CityTextures) {
        GLES30.glUniform1i(wMatType, matType.id)
        val albTex: Int
        val auxTex: Int
        when (matType) {
            WorldMaterialType.ROAD -> { albTex = ct.roadAlbedo; auxTex = ct.roadWetMacro }
            WorldMaterialType.CONCRETE -> { albTex = ct.concreteAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.BARRIER_CONCRETE -> { albTex = ct.barrierConcreteAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.DARK_METAL -> { albTex = ct.concreteAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.TUNNEL_WALL -> { albTex = ct.tunnelWallAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.GLASS_TOWER -> { albTex = ct.glassFacadeAlbedo; auxTex = ct.glassFacadeEmissive }
            WorldMaterialType.COMMERCIAL_TOWER -> { albTex = ct.commercialFacadeAlbedo; auxTex = ct.commercialFacadeEmissive }
            WorldMaterialType.RESIDENTIAL_TOWER -> { albTex = ct.residentialFacadeAlbedo; auxTex = ct.residentialFacadeEmissive }
            WorldMaterialType.TECH_TOWER -> { albTex = ct.techFacadeAlbedo; auxTex = ct.techFacadeEmissive }
            WorldMaterialType.SHOWA_BLOCK -> { albTex = ct.showaFacadeAlbedo; auxTex = ct.showaFacadeEmissive }
            WorldMaterialType.BRUTALIST_TOWER -> { albTex = ct.brutalistFacadeAlbedo; auxTex = ct.brutalistFacadeEmissive }
            WorldMaterialType.TERRACOTTA_TOWER -> { albTex = ct.terracottaFacadeAlbedo; auxTex = ct.terracottaFacadeEmissive }
            WorldMaterialType.CURTAIN_TOWER -> { albTex = ct.curtainFacadeAlbedo; auxTex = ct.curtainFacadeEmissive }
            WorldMaterialType.NEON_SIGN -> { albTex = ct.neonSignAtlas; auxTex = texManager.blackTexId }
            WorldMaterialType.GANTRY_SIGN -> { albTex = ct.gantrySignAtlas; auxTex = texManager.blackTexId }
            WorldMaterialType.SIDEWALK -> { albTex = ct.sidewalkAlbedo; auxTex = ct.roadWetMacro }
            WorldMaterialType.PROP_ATLAS -> { albTex = ct.streetPropAtlas; auxTex = texManager.blackTexId }
            WorldMaterialType.FOLIAGE -> { albTex = ct.foliageAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.CURVE_CHEVRON -> { albTex = ct.curveChevronAlbedo; auxTex = ct.roadWetMacro }
            else -> { albTex = texManager.whiteTexId; auxTex = texManager.blackTexId }
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, albTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, auxTex)
    }

    private fun drawWorld(
        world: CityWorld,
        ct: CityTextures,
        quality: QualityLevel,
        usePost: Boolean,
        tunnelFac: Float,
        ex: Float, ey: Float, ez: Float,
        elapsed: Float
    ) {
        val fx = sin(car.h)
        val fz = cos(car.h)
        val lx = fz
        val lz = -fx

        GLES30.glUseProgram(worldProg)
        GLES30.glUniformMatrix4fv(wVP, 1, false, vp, 0)
        GLES30.glUniform3f(wCam, ex, ey, ez)
        GLES30.glUniform1f(wTime, elapsed)
        GLES30.glUniform1i(wAlbedo, 0)
        GLES30.glUniform1i(wAux, 1)
        GLES30.glUniform1i(wNormalDetail, 2)
        GLES30.glUniform1f(wWetEnabled, if (quality.wetReflections) 1f else 0f)
        GLES30.glUniform1f(wMicroDetail, if (quality.microSurfaceDetail) 1f else 0f)
        GLES30.glUniform1i(wQualityTier, quality.tierIndex)
        GLES30.glUniform1f(wHdr, if (usePost) 1f else 0f)
        GLES30.glUniform1f(wTunnelFactor, tunnelFac)
        GLES30.glUniform1i(wLampCount, quality.activeLamps)
        GLES30.glUniform1i(wNeonCount, quality.activeNeons)
        GLES30.glUniform3fv(wLamps, 8, lampPosBuf, 0)
        GLES30.glUniform3fv(wLampCols, 8, lampColBuf, 0)
        GLES30.glUniform3fv(wNeonPos, 4, neonPosBuf, 0)
        GLES30.glUniform3fv(wNeonCol, 4, neonColBuf, 0)

        // Привязываем выделенную нормал-мапу асфальта один раз в слот 2
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ct.roadNormalDetail)

        val headY = 0.59f + car.y
        GLES30.glUniform3f(wHeadL, car.x + fx * 2.05f + lx * 0.56f, headY, car.z + fz * 2.05f + lz * 0.56f)
        GLES30.glUniform3f(wHeadR, car.x + fx * 2.05f - lx * 0.56f, headY, car.z + fz * 2.05f - lz * 0.56f)
        val dl = sqrt(fx * fx + 0.08f * 0.08f + fz * fz)
        GLES30.glUniform3f(wHeadDir, fx / dl, -0.08f / dl, fz / dl)

        GLES30.glUniform3f(wTailPos, car.x - fx * 2.25f, 0.72f + car.y, car.z - fz * 2.25f)
        GLES30.glUniform1f(wBrake, if (car.isBraking) 1f else 0f)
        GLES30.glUniform1f(wReverse, if (car.isReversing) 1f else 0f)
        GLES30.glUniform3f(wFlamePos, exhaustFlame.worldTipX, exhaustFlame.worldTipY, exhaustFlame.worldTipZ)
        GLES30.glUniform1f(wFlameInt, exhaustFlame.flameIntensity)
        GLES30.glUniformMatrix4fv(wLightVP, 1, false, shadowMapper.lightVP, 0)
        GLES30.glUniform1i(wShadowMap, 3)
        GLES30.glUniform1f(wShadowEnabled, if (shadowMapper.ready) 1f else 0f)
        GLES30.glUniform1f(wShadowTexel, if (shadowMapper.mapSize > 0) 1f / shadowMapper.mapSize else 0f)
        if (shadowMapper.ready) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowMapper.depthTexId)
        }

        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)

        bindWorldMaterial(WorldMaterialType.CONCRETE, ct)
        world.groundMesh.draw()

        var lastMatId = -1
        val maxLod = quality.maxLodTier
        for (ci in 0 until world.chunks.size) {
            val chunk = world.chunks[ci]
            if (!frustum.isAabbVisible(chunk.aabb)) continue
            val batches = chunk.batches
            for (bi in 0 until batches.size) {
                val b = batches[bi]
                if (b.lodTier > maxLod) continue
                if (!frustum.isAabbVisible(b.aabb)) continue
                if (b.materialType.id != lastMatId) {
                    bindWorldMaterial(b.materialType, ct)
                    lastMatId = b.materialType.id
                }
                b.mesh.draw()
            }
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    private fun drawModelList(items: List<DrawItem>, transparentPass: Boolean) {
        var lastTex = -1
        var lastDoubleSided = false
        if (transparentPass) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
        } else {
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glDepthMask(true)
        }
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glFrontFace(GLES30.GL_CCW)

        for (i in 0 until items.size) {
            val item = items[i]
            val node = item.node
            val part = item.part
            val mat = part.material

            if (mat.doubleSided != lastDoubleSided) {
                if (mat.doubleSided) GLES30.glDisable(GLES30.GL_CULL_FACE)
                else GLES30.glEnable(GLES30.GL_CULL_FACE)
                lastDoubleSided = mat.doubleSided
            }

            if (mat.textureId != lastTex) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.textureId)
                lastTex = mat.textureId
            }

            GLES30.glUniformMatrix4fv(mModel, 1, false, node.worldMatrix, 0)
            GLES30.glUniform1f(mHasTex, if (mat.hasTexture) 1f else 0f)
            GLES30.glUniform1f(mIgnoreTexAlpha, if (mat.ignoreTextureAlpha) 1f else 0f)
            GLES30.glUniform1i(
                mAlphaMode,
                when (mat.alphaMode) {
                    AlphaMode.OPAQUE -> 0
                    AlphaMode.MASK -> 1
                    AlphaMode.BLEND -> 2
                }
            )
            GLES30.glUniform1f(mAlphaCutoff, mat.alphaCutoff)
            GLES30.glUniform3f(mBaseColor, mat.baseColor[0], mat.baseColor[1], mat.baseColor[2])
            GLES30.glUniform1f(mOpacity, mat.opacity)
            GLES30.glUniform1f(mMetallic, mat.metallic)
            GLES30.glUniform1f(mRoughness, mat.roughness)
            GLES30.glUniform1f(mClearcoat, mat.clearcoat)

            val emR = mat.emissiveColor[0] * mat.emissiveStrength + node.emissiveBoostColor[0] * node.emissiveBoost
            val emG = mat.emissiveColor[1] * mat.emissiveStrength + node.emissiveBoostColor[1] * node.emissiveBoost
            val emB = mat.emissiveColor[2] * mat.emissiveStrength + node.emissiveBoostColor[2] * node.emissiveBoost
            GLES30.glUniform3f(mEmissive, emR, emG, emB)
            GLES30.glUniform1f(mUnlitNightMix, mat.unlitNightMix)

            part.mesh.draw()
        }

        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
    }

    private fun drawLandmarkPart(mesh: IndexedMesh, mat: MaterialRuntime, worldMat: FloatArray) {
        if (mat.doubleSided) GLES30.glDisable(GLES30.GL_CULL_FACE) else GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.textureId)
        GLES30.glUniformMatrix4fv(mModel, 1, false, worldMat, 0)
        GLES30.glUniform1f(mHasTex, if (mat.hasTexture) 1f else 0f)
        GLES30.glUniform1f(mIgnoreTexAlpha, 1f)
        GLES30.glUniform1i(mAlphaMode, 0)
        GLES30.glUniform1f(mAlphaCutoff, 0.5f)
        GLES30.glUniform3f(mBaseColor, mat.baseColor[0], mat.baseColor[1], mat.baseColor[2])
        GLES30.glUniform1f(mOpacity, 1f)
        GLES30.glUniform1f(mMetallic, mat.metallic)
        GLES30.glUniform1f(mRoughness, mat.roughness)
        GLES30.glUniform1f(mClearcoat, mat.clearcoat)
        GLES30.glUniform3f(mEmissive, mat.emissiveColor[0], mat.emissiveColor[1], mat.emissiveColor[2])
        GLES30.glUniform1f(mUnlitNightMix, mat.unlitNightMix)
        mesh.draw()
    }

    private fun drawLandmarks(quality: QualityLevel, camX: Float, camZ: Float) {
        if (!landmarkProps.loaded) return
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)
        for (i in 0 until landmarkProps.instances.size) {
            val inst = landmarkProps.instances[i]
            if (!frustum.isAabbVisible(inst.worldAabb)) continue
            val dx = inst.placement.x - camX
            val dz = inst.placement.z - camZ
            val distSq = dx * dx + dz * dz
            val parts = landmarkProps.selectPartsForInstance(inst, distSq, quality) ?: continue
            for (pIdx in 0 until parts.size) {
                val part = parts[pIdx]
                drawLandmarkPart(part.mesh, part.material, inst.worldMatrix)
            }
        }
        GLES30.glDisable(GLES30.GL_CULL_FACE)
    }

    private fun renderShadowPass(world: CityWorld?, assembly: CarAssembly?, quality: QualityLevel) {
        shadowMapper.ensureSize(quality.shadowMapSize)
        if (!shadowMapper.ready) return

        val cfx = sin(car.h); val cfz = cos(car.h)
        val centerX = car.x + cfx * 14f
        val centerZ = car.z + cfz * 14f
        shadowMapper.updateLightMatrix(centerX, centerZ)
        shadowMapper.beginShadowPass()

        if (world != null) {
            shadowMapper.setIdentityModel()
            val maxLod = quality.maxLodTier
            for (ci in 0 until world.chunks.size) {
                val chunk = world.chunks[ci]
                val a = chunk.aabb
                if (a.maxX < centerX - 58f || a.minX > centerX + 58f || a.maxZ < centerZ - 58f || a.minZ > centerZ + 58f) continue
                val batches = chunk.batches
                for (bi in 0 until batches.size) {
                    val b = batches[bi]
                    if (b.lodTier > maxLod) continue
                    if (b.materialType == WorldMaterialType.ROAD || b.materialType == WorldMaterialType.CURVE_CHEVRON || b.materialType == WorldMaterialType.SIDEWALK) continue
                    val ba = b.aabb
                    if (ba.maxX < centerX - 52f || ba.minX > centerX + 52f || ba.maxZ < centerZ - 52f || ba.minZ > centerZ + 52f) continue
                    b.mesh.draw()
                }
            }
        }

        if (landmarkProps.loaded) {
            for (i in 0 until landmarkProps.instances.size) {
                val inst = landmarkProps.instances[i]
                val dx = inst.placement.x - centerX
                val dz = inst.placement.z - centerZ
                if (dx * dx + dz * dz > 48f * 48f) continue
                shadowMapper.setModelMatrix(inst.worldMatrix)
                val parts = inst.bundle.parts
                for (p in 0 until parts.size) parts[p].mesh.draw()
            }
        }

        if (assembly != null) {
            val items = assembly.opaqueDrawList
            for (i in 0 until items.size) {
                val it = items[i]
                shadowMapper.setModelMatrix(it.node.worldMatrix)
                it.part.mesh.draw()
            }
        }

        GLES30.glBindVertexArray(0)
        shadowMapper.endShadowPass()
    }

    override fun onDrawFrame(gl: GL10?) {
        if (!glReady) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glClearColor(0.02f, 0.03f, 0.06f, 1f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            hud = loadError ?: "ЗАГРУЗКА..."
            return
        }
        try {
        frameCounter++
        if (pendingLandmarkLoad && frameCounter >= 2) {
            pendingLandmarkLoad = false
            landmarkProps.load(context.assets, texManager, track, cityTextures?.streetPropAtlas ?: texManager.whiteTexId)
            val builtWorld = cityWorld
            if (builtWorld != null && landmarkProps.lanternLights.isNotEmpty()) {
                (builtWorld.neonLights as? MutableList<WorldPointLight>)?.addAll(landmarkProps.lanternLights)
            }
        }
        val now = System.nanoTime()
        val dt = min((now - last) / 1e9f, 0.05f)
        val elapsed = (now - startNs) / 1e9f
        last = now

        val quality = GraphicsSettings.quality

        // Пересборка текстур и буфера bloom при смене профиля LOW / MED / HIGH / ULTRA без утечек памяти
        if (quality.texResolutionTier != activeTexTier || quality.shadowTexSize != activeShadowSize) {
            cityTextures?.release()
            cityTextures = CityTextures(texManager, quality.texResolutionTier, quality.shadowTexSize)
            activeTexTier = quality.texResolutionTier
            activeShadowSize = quality.shadowTexSize
        }
        if (quality.bloomEnabled) {
            postProcessor.resize(surfaceW, surfaceH, quality.bloomHalfRes)
        }

        if (Input.reset) {
            car.reset()
            driftEffects.reset()
            sparksEffect.reset()
            exhaustFlame.reset()
            orbitalCamera.resetToDriving(car.h)
            Input.reset = false
        }
        var rem = dt
        while (rem > 0f) {
            val s = min(rem, 1f / 180f)
            car.update(s)
            rem -= s
        }

        driftEffects.update(dt, car.physics, quality)
        sparksEffect.update(dt, car.physics)

        sound.speed = car.speed
        sound.slip = car.slip
        sound.gas = Input.gas || car.reverseThrottle > 0.05f
        sound.engineRpm = car.rpm
        sound.gear = car.gear

        carAssembly?.syncFromPhysics(car.physics, car.isBraking, car.isReversing, headlightsOn = true, dt = dt)
        exhaustFlame.update(dt, car, Input.gas, carAssembly?.rootNode?.worldMatrix)

        orbitalCamera.update(dt, elapsed, car, track, quality)
        val ex = orbitalCamera.eyeX
        val ey = orbitalCamera.eyeY
        val ez = orbitalCamera.eyeZ
        val tx = orbitalCamera.lookX
        val ty = orbitalCamera.lookY
        val tz = orbitalCamera.lookZ
        val fov = orbitalCamera.fovDeg
        Matrix.perspectiveM(proj, 0, fov, aspect, 0.35f, 980f)
        Matrix.setLookAtM(view, 0, ex, ey, ez, tx, ty, tz, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        frustum.extractFromVP(vp)

        // 0. Проход динамической карты теней (512 / 1024 / 2048px)
        renderShadowPass(cityWorld, carAssembly, quality)

        val usePost = quality.bloomEnabled && postProcessor.ready
        if (usePost) {
            postProcessor.beginScene()
        } else {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, surfaceW, surfaceH)
        }

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        var fwdX = tx - ex; var fwdY = ty - ey; var fwdZ = tz - ez
        val fLen = sqrt(fwdX * fwdX + fwdY * fwdY + fwdZ * fwdZ)
        fwdX /= fLen; fwdY /= fLen; fwdZ /= fLen
        var rX = -fwdZ; var rZ = fwdX
        val rLen = sqrt(rX * rX + rZ * rZ)
        rX /= rLen; rZ /= rLen
        val uX = -rZ * fwdY
        val uY = rZ * fwdX - rX * fwdZ
        val uZ = rX * fwdY

        // 1. Ночное небо Токио
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glUseProgram(skyProg)
        GLES30.glUniform3f(uSkyFwd, fwdX, fwdY, fwdZ)
        GLES30.glUniform3f(uSkyRight, rX, 0f, rZ)
        GLES30.glUniform3f(uSkyUp, uX, uY, uZ)
        GLES30.glUniform1f(uSkyTanFov, tan(Math.toRadians(fov * 0.5)).toFloat())
        GLES30.glUniform1f(uSkyAspect, aspect)
        GLES30.glUniform1f(uSkyTime, elapsed)
        GLES30.glUniform1f(uSkyHdr, if (usePost) 1f else 0f)
        GLES30.glBindVertexArray(skyVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        GLES30.glDepthMask(true)

        // 2. Город и детализированный асфальт
        updateNearestLights(quality)
        val tunnelFac = car.tunnelFactor
        val ct = cityTextures
        val world = cityWorld
        if (world != null && ct != null) {
            drawWorld(world, ct, quality, usePost, tunnelFac, ex, ey, ez, elapsed)

            // 3. Постепенно исчезающие мягкие следы шин и двухслойная тень под Silvia S15
            driftEffects.drawGroundOverlays(
                vp = vp,
                carX = car.x,
                carZ = car.z,
                carYaw = car.h,
                shadowTexId = ct.carShadowTex,
                hdrOutput = usePost,
                drawSkids = quality.skidMarks
            )
        }

        // 4. Загруженные 3D GLB-ориентиры (Japanese Tavern OPT+LOD) и Nissan Silvia Spec-R
        val assembly = carAssembly
        if (assembly != null || landmarkProps.loaded) {
            GLES30.glUseProgram(modelProg)
            GLES30.glUniformMatrix4fv(mVP, 1, false, vp, 0)
            GLES30.glUniform3f(mCam, ex, ey, ez)
            GLES30.glUniform1i(mLampCount, quality.activeLamps)
            GLES30.glUniform1i(mNeonCount, quality.activeNeons)
            GLES30.glUniform1i(mQualityTier, quality.tierIndex)
            GLES30.glUniform1f(mTunnelFactor, tunnelFac)
            GLES30.glUniform3fv(mLamps, 8, lampPosBuf, 0)
            GLES30.glUniform3fv(mLampCols, 8, lampColBuf, 0)
            GLES30.glUniform3fv(mNeonPos, 4, neonPosBuf, 0)
            GLES30.glUniform3fv(mNeonCol, 4, neonColBuf, 0)
            GLES30.glUniform3f(mFlamePos, exhaustFlame.worldTipX, exhaustFlame.worldTipY, exhaustFlame.worldTipZ)
            GLES30.glUniform1f(mFlameInt, exhaustFlame.flameIntensity)
            GLES30.glUniformMatrix4fv(mLightVP, 1, false, shadowMapper.lightVP, 0)
            GLES30.glUniform1i(mShadowMap, 3)
            GLES30.glUniform1f(mShadowEnabled, if (shadowMapper.ready) 1f else 0f)
            GLES30.glUniform1f(mShadowTexel, if (shadowMapper.mapSize > 0) 1f / shadowMapper.mapSize else 0f)
            if (shadowMapper.ready) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowMapper.depthTexId)
            }
            GLES30.glUniform1f(mHdr, if (usePost) 1f else 0f)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glUniform1i(mTex, 0)

            drawLandmarks(quality, ex, ez)

            if (assembly != null) {
                drawModelList(assembly.opaqueDrawList, transparentPass = false)
                drawModelList(assembly.transparentDrawList, transparentPass = true)
            }
            GLES30.glBindVertexArray(0)
        }

        // 5. Короткие синие вспышки пламени из выхлопной трубы S15 + искры от столкновений
        if (assembly != null) {
            exhaustFlame.draw(vp, assembly.rootNode.worldMatrix, elapsed, usePost)
        }
        sparksEffect.draw(vp, ex, ey, ez, usePost)

        // 6. Объёмный вращающийся дым дрифта и торможения
        if (ct != null && quality.driftParticles) {
            val cFx = sin(car.h); val cFz = cos(car.h)
            driftEffects.drawSmoke(
                vp = vp,
                camRightX = rX, camRightY = 0f, camRightZ = rZ,
                camUpX = uX, camUpY = uY, camUpZ = uZ,
                tailX = car.x - cFx * 2.25f,
                tailY = 0.72f + car.y,
                tailZ = car.z - cFz * 2.25f,
                lampX = lampPosBuf[0],
                lampY = lampPosBuf[1],
                lampZ = lampPosBuf[2],
                flameX = exhaustFlame.worldTipX,
                flameY = exhaustFlame.worldTipY,
                flameZ = exhaustFlame.worldTipZ,
                flameInt = exhaustFlame.flameIntensity,
                braking = car.isBraking,
                smokeTexId = ct.smokeSprite,
                hdrOutput = usePost
            )
        }

        // 6. Постобработка (контролируемый Bloom + ULTRA Anamorphic Streak + Filmic Tone Mapping)
        if (usePost) {
            val speedFxAmt = if (quality.speedFx) ((car.speed - 32f) / 34f).coerceIn(0f, 1f) else 0f
            postProcessor.endSceneAndPresent(
                bloomStrength = quality.bloomStrength,
                bloomPasses = quality.bloomPasses,
                speedFx = speedFxAmt,
                sharpenStrength = quality.sharpenStrength
            )
        }

        val err = loadError
        hud = if (err != null) {
            err
        } else {
            val driftDeg = abs(car.driftAngleDeg).toInt()
            val driftTag = if (driftDeg >= 10) "  ${driftDeg}°" else ""
            val gearStr = if (car.isReversing || car.gear == 0) "R" else "G${car.gear}"
            String.format(
                Locale.US, "%3d km/h  %s%s  [СЕК %s]  КРУГ %d  %s  ЛУЧШИЙ %s",
                (car.speed * 3.6f).toInt(), gearStr, driftTag, car.sectionCode, car.lap,
                fmt(car.lapTime), if (car.best > 0f) fmt(car.best) else "--"
            )
        }
        } catch (t: Throwable) {
            val msg = "RENDER ERROR: ${t.javaClass.simpleName}: ${t.message}"
            loadError = msg
            hud = msg
        }
    }
}

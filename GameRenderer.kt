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
    private val frustum = FrustumCuller()
    private val postProcessor = PostProcessor()
    private val driftEffects = DriftEffects()

    private var cityTextures: CityTextures? = null
    private var activeTexTier = -1
    private var cityWorld: CityWorld? = null
    private var carAssembly: CarAssembly? = null
    private var loadError: String? = null
    private var skyVao = 0

    // Шейдер мира (реалистичный асфальт без фиолетовых пятен, читаемые указатели, 5 фасадов с рандомизацией)
    private var worldProg = 0
    private var wVP = 0
    private var wCam = 0
    private var wTime = 0
    private var wMatType = 0
    private var wAlbedo = 0
    private var wAux = 0
    private var wWetEnabled = 0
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

    // Шейдер Nissan Silvia S15 (двухслойный GGX PBR + Clearcoat + процедурный Tokyo IBL)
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
    private var mHdr = 0

    // Шейдер ночного неба Токио (нейтральная полночная палитра без фиолетового перекоса)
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
    private val lampPosBuf = FloatArray(24)   // до 8 ближайших фонарей/LED тоннеля * 3
    private val lampColBuf = FloatArray(24)   // до 8 цветов фонарей * 3
    private val neonPosBuf = FloatArray(12)   // до 4 ближайших неонов * 3
    private val neonColBuf = FloatArray(12)   // до 4 цветов неонов * 3
    private val pickIdx = IntArray(8)
    private val pickDist = FloatArray(8)

    private var surfaceW = 1
    private var surfaceH = 1
    private var aspect = 1.8f
    private var last = 0L
    private var startNs = 0L
    private var camH = car.h
    private var camLatOffset = 0f

    @Volatile var hud: String = ""

    fun pauseSound() = sound.stop()
    fun resumeSound() = sound.start()

    // === 1. ШЕЙДЕР НОЧНОГО НЕБА (НАТУРАЛЬНЫЙ НОЧНОЙ ТОКИО: ГЛУБОКИЙ ИНДИГО + ТЁПЛОЕ НАТРИЕВОЕ ЗАРЕВО) ===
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

    // Реалистичное ночное небо Токио: тёмный сине-графитовый зенит + холодный горизонт + лёгкое тёплое зарево города
    vec3 zenith = vec3(0.005, 0.011, 0.028);
    vec3 midSky = vec3(0.014, 0.024, 0.052);
    vec3 horizon = vec3(0.024, 0.032, 0.052);
    vec3 cityGlow = vec3(0.085, 0.058, 0.038);

    vec3 col = mix(horizon, midSky, pow(y, 0.45));
    col = mix(col, zenith, smoothstep(0.18, 0.85, y));
    col += cityGlow * exp(-y * 9.0) * 0.58;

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
        vec3 cloudCol = mix(vec3(0.028, 0.034, 0.054), vec3(0.11, 0.13, 0.20), pow(mDot, 4.0));
        cloudCol += vec3(0.075, 0.052, 0.036) * exp(-y * 4.5);
        col = mix(col, cloudCol, cloudMask * 0.58);
    }

    if (uHdr < 0.5) {
        col = col / (col + vec3(0.8));
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    outColor = vec4(col, 1.0);
}
"""

    // === 2. ШЕЙДЕР ГОРОДА И РЕАЛИСТИЧНОГО АСФАЛЬТА (ФИКС ФИОЛЕТОВЫХ ПЯТЕН, ЗНАКОВ И ПОВТОРОВ ФАСАДОВ) ===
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
uniform float uWetEnabled;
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

out vec4 outColor;

float hash21(vec2 p) {
    p = fract(p * vec2(127.1, 311.7));
    p += dot(p, p + 34.53);
    return fract(p.x * p.y);
}

vec3 decodeFixtureColor(float codeU) {
    if (codeU < 0.15) return vec3(1.0, 0.80, 0.48);   // тёплый уличный фонарь / тоннельный LED
    if (codeU < 0.35) return vec3(0.92, 0.96, 1.0);   // белый LED / катафот
    if (codeU < 0.55) return vec3(1.0, 0.54, 0.12);   // янтарный катафот / Tokyo Tower
    if (codeU < 0.75) return vec3(0.16, 0.84, 1.0);   // неоновый циан
    return vec3(1.0, 0.18, 0.38);                     // токийский красный неон
}

float headlightBeam(vec3 worldPos, vec3 n, vec3 headPos, vec3 headDir) {
    vec3 toP = worldPos - headPos;
    float dist = length(toP);
    vec3 dir = toP / max(dist, 0.001);
    float dCos = dot(dir, headDir);
    float core = smoothstep(0.91, 0.985, dCos) * 1.45;
    float spill = smoothstep(0.76, 0.93, dCos) * 0.58;
    float att = clamp(1.0 - dist / 92.0, 0.0, 1.0);
    att = att * att;
    return (core + spill) * att * max(dot(n, -dir), 0.0);
}

void main() {
    vec3 n = normalize(vNrm);
    vec3 viewDir = normalize(uCam - vWorld);

    vec3 baseCol = vec3(0.1);
    vec3 emiCol = vec3(0.0);
    float specPow = 24.0;
    float specStr = 0.22;
    float wetness = 0.0;

    if (uMatType == 0) {
        // РЕАЛИСТИЧНЫЙ НОЧНОЙ АСФАЛЬТ SHUTOKU (без фиолетовых пятен и эффекта зеркала по всей дороге!)
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(2.05));

        // Многомасштабная карта локальной влажности и микрорельефа
        vec2 wetUv = vWorld.xz * 0.017;
        vec3 wetSample = texture(uAux, wetUv).rgb;
        float wetDetail = texture(uAux, vWorld.xz * 0.053 + vec2(0.37, 0.71)).r;
        // Внутри тоннелей дорога суше, снаружи — локальные влажные пятна (~22% площади)
        wetness = clamp(wetSample.r * (0.65 + 0.55 * wetDetail) - 0.12, 0.0, 0.82) * uWetEnabled * (1.0 - uTunnelFactor * 0.65);

        float bumpC = wetSample.g;
        float bumpX = texture(uAux, wetUv + vec2(0.003, 0.0)).g;
        float bumpZ = texture(uAux, wetUv + vec2(0.0, 0.003)).g;
        float bumpAmt = mix(0.26, 0.04, wetness);
        n = normalize(vec3((bumpC - bumpX) * bumpAmt, 1.0, (bumpC - bumpZ) * bumpAmt));

        // Влажные участки слегка темнее по альбедо и отражают источники света (но НЕ фиолетовым пятном!)
        baseCol *= mix(1.0, 0.64, wetness);
        float rough = mix(wetSample.b, 0.18, wetness * 0.7);
        specPow = mix(115.0, 14.0, rough);
        specStr = mix(1.55, 0.18, rough);
    } else if (uMatType == 1) {
        // БЕТОН ОТБОЙНИКОВ, ЭСТАКАД, ОПОР И МОСТА
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(2.0)) * 0.74;
        specPow = 18.0;
        specStr = 0.16;
    } else if (uMatType == 2) {
        // ОБЛИЦОВАННЫЕ ПЛИТКОЙ СТЕНЫ ТОННЕЛЕЙ SHUTOKU C1
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.95)) * 0.85;
        specPow = 36.0;
        specStr = 0.34;
    } else if (uMatType >= 3 && uMatType <= 7) {
        // 5 АРХИТЕКТУРНЫХ ФАСАДОВ ТОКИО + МИРОВАЯ РАНДОМИЗАЦИЯ ЗДАНИЙ И ОКОН (НЕТ КЛОНОВ!)
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(2.0));

        // Уникальный сид на каждое здание + этаж (убирает ощущение повторения фасадов!)
        vec2 bldCell = floor(vWorld.xz * 0.045);
        float bldSeed = hash21(bldCell);
        vec3 bldTint = mix(vec3(0.84, 0.88, 0.96), vec3(1.12, 1.05, 0.96), bldSeed);
        baseCol *= bldTint;

        if (abs(n.y) < 0.55) {
            vec3 winEmi = texture(uAux, vUv).rgb;
            vec3 winLin = pow(max(winEmi, vec3(0.0)), vec3(1.85));

            // Индивидуальная модуляция освещённости по этажам и офисным секциям в мировых координатах
            float floorIdx = floor(vWorld.y * 0.27);
            float winCol = floor((abs(n.x) > 0.5 ? vWorld.z : vWorld.x) * 0.32);
            float winRnd = hash21(vec2(winCol + bldSeed * 31.0, floorIdx + bldSeed * 17.0));
            float floorRnd = hash21(vec2(bldSeed * 53.0, floorIdx));
            // Случайный тёмный технический этаж
            float techFloorMask = step(0.10, floorRnd);
            float winActive = smoothstep(0.18, 0.42, winRnd) * techFloorMask;
            float brightness = 0.55 + 0.70 * hash21(vec2(winCol * 1.3, floorIdx * 2.1 + bldSeed * 9.0));

            // Разнообразие цветовой температуры между зданиями (тёплый / нейтральный / холодный LED)
            vec3 tempShift = mix(vec3(1.08, 0.96, 0.82), vec3(0.86, 0.98, 1.12), fract(bldSeed * 7.3));
            float facadeBoost = (uMatType == 3 || uMatType == 6) ? 1.28 : 1.15;
            emiCol = winLin * tempShift * winActive * brightness * facadeBoost;

            if (uMatType == 3 || uMatType == 6) {
                float fres = pow(1.0 - max(dot(n, viewDir), 0.0), 2.8);
                vec3 skyRefl = mix(vec3(0.018, 0.028, 0.056), vec3(0.068, 0.075, 0.098), fres);
                baseCol = mix(baseCol, skyRefl, 0.52);
                specPow = 76.0;
                specStr = 1.05;
            } else {
                specPow = 28.0;
                specStr = 0.28;
            }
        } else {
            baseCol = vec3(0.042, 0.045, 0.052);
            specStr = 0.10;
        }
    } else if (uMatType == 8) {
        // НЕОНОВЫЕ ВЫВЕСКИ НА ЯПОНСКОМ И АНГЛИЙСКОМ (контролируемое свечение — текст остаётся читаемым!)
        vec3 signTex = texture(uAlbedo, vUv).rgb;
        vec3 linSign = pow(max(signTex, vec3(0.0)), vec3(1.75));
        baseCol = linSign * 0.28;
        emiCol = linSign * 1.55;
        specStr = 0.20;
    } else if (uMatType == 9) {
        // ЗЕЛЁНЫЕ ДОРОЖНЫЕ УКАЗАТЕЛИ SHUTOKU И ЗНАКИ (ФИКС ПЕРЕСВЕТА: строго ниже порога bloom!)
        vec3 signTex = texture(uAlbedo, vUv).rgb;
        vec3 linSign = pow(max(signTex, vec3(0.0)), vec3(1.9));
        baseCol = linSign * 0.46;
        emiCol = linSign * 0.26;
        specPow = 24.0;
        specStr = 0.16;
    } else if (uMatType == 10) {
        // УЛИЧНЫЕ ФОНАРИ, ТОННЕЛЬНЫЕ LED, КАТАФОТЫ, КОРОНЫ БАШЕН
        vec3 fc = decodeFixtureColor(vUv.x);
        baseCol = fc * 0.25;
        emiCol = fc * 2.25;
    } else if (uMatType == 11) {
        // МИГАЮЩИЕ АВИАЦИОННЫЕ МАЯЧКИ
        float pulse = 0.25 + 0.75 * pow(0.5 + 0.5 * sin(uTime * 3.1 + vWorld.x * 0.07 + vWorld.z * 0.05), 4.0);
        baseCol = vec3(0.3, 0.02, 0.02);
        emiCol = vec3(2.6, 0.10, 0.06) * pulse;
    }

    // Ночной эмбиент + лунный свет (приглушается внутри тоннелей!)
    float openSky = 1.0 - uTunnelFactor * 0.72;
    float hemi = 0.5 + 0.5 * n.y;
    vec3 amb = mix(vec3(0.026, 0.030, 0.044), vec3(0.062, 0.076, 0.125), hemi) * openSky;
    amb += vec3(0.032, 0.028, 0.022) * uTunnelFactor; // мягкий тёплый отсвет стен тоннеля
    vec3 moon = normalize(vec3(-0.32, 0.36, 0.87));
    float dif = max(dot(n, moon), 0.0) * 0.20 * openSky;
    vec3 light = amb + vec3(0.68, 0.80, 1.0) * dif;
    vec3 specTotal = vec3(0.0);

    // 4 / 6 / 8 ближайших фонарей магистрали и потолочных LED тоннеля
    for (int i = 0; i < 8; i++) {
        if (i >= uLampCount) break;
        vec3 toL = uLamps[i] - vWorld;
        float d2 = dot(toL, toL);
        float att = 1.0 / (1.0 + d2 * 0.0062);
        vec3 lDir = toL * inversesqrt(max(d2, 0.01));
        float ndl = max(dot(n, lDir), 0.0);
        vec3 lCol = uLampCols[i];
        light += lCol * ndl * att * 1.18;

        vec3 hDir = normalize(lDir + viewDir);
        float sp = pow(max(dot(n, hDir), 0.0), specPow);
        specTotal += lCol * sp * att * specStr * 0.90;

        // Реалистичные вытянутые дорожки отражения тёплых фонарей на влажных участках дороги
        if (uMatType == 0 && wetness > 0.10) {
            vec3 hWet = normalize(lDir + viewDir * vec3(1.0, 0.34, 1.0));
            float streak = pow(max(dot(n, hWet), 0.0), 48.0);
            specTotal += lCol * streak * att * wetness * 0.58;
        }
    }

    // 0 / 2 / 4 ближайших неоновых вывески (аккуратный локальный отсвет без фиолетовых пятен!)
    for (int i = 0; i < 4; i++) {
        if (i >= uNeonCount) break;
        vec3 toN = uNeonPos[i] - vWorld;
        float d2 = dot(toN, toN);
        float att = 1.0 / (1.0 + d2 * 0.0055);
        vec3 nDir = toN * inversesqrt(max(d2, 0.01));
        float ndl = max(dot(n, nDir), 0.0);
        light += uNeonCol[i] * ndl * att * 0.24;
        if (uMatType == 0 && wetness > 0.12) {
            vec3 hN = normalize(nDir + viewDir * vec3(1.0, 0.45, 1.0));
            float spN = pow(max(dot(n, hN), 0.0), 46.0);
            specTotal += uNeonCol[i] * spN * att * wetness * 0.52;
        }
    }

    // Нейтральное отражение ночного неба на локальных влажных участках асфальта (0% фиолетового!)
    if (uMatType == 0 && wetness > 0.10) {
        float fres = pow(1.0 - max(dot(n, viewDir), 0.0), 3.4);
        vec3 skyPuddle = mix(vec3(0.014, 0.022, 0.038), vec3(0.042, 0.048, 0.064), fres) * openSky;
        specTotal += skyPuddle * wetness * (0.25 + 0.75 * fres);
    }

    // Две передние ксеноновые фары Silvia S15
    float headSum = headlightBeam(vWorld, n, uHeadL, uHeadDir) + headlightBeam(vWorld, n, uHeadR, uHeadDir);
    light += headSum * vec3(0.94, 0.97, 1.0) * 2.45;
    if (uMatType == 0 && wetness > 0.12 && headSum > 0.01) {
        specTotal += vec3(0.88, 0.94, 1.0) * headSum * wetness * 0.22;
    }

    // Задние фонари, стоп-сигналы и белый свет заднего хода на асфальте
    vec3 toT = uTailPos - vWorld;
    float dt2 = dot(toT, toT);
    float tailAtt = 1.0 / (1.0 + dt2 * 0.14);
    float tailBoost = mix(0.85, 2.35, uBrake);
    vec3 tailCol = mix(vec3(1.0, 0.045, 0.025), vec3(0.95, 0.92, 0.86), uReverse * 0.75);
    vec3 tailDir = toT * inversesqrt(max(dt2, 0.01));
    light += tailCol * max(dot(n, tailDir), 0.0) * tailAtt * tailBoost;
    if (uMatType == 0 && wetness > 0.10) {
        vec3 hT = normalize(tailDir + viewDir);
        float spT = pow(max(dot(n, hT), 0.0), 38.0);
        specTotal += tailCol * spT * tailAtt * tailBoost * wetness * 1.15;
    }

    // Ограничиваем итоговую яркость зелёных дорожных указателей, чтобы текст всегда оставался чётким
    vec3 col = baseCol * light + specTotal + emiCol;
    if (uMatType == 9) {
        col = min(col, vec3(0.76));
    }

    // Реалистичная ночная дымка горизонта (глубокий сине-графитовый, без фиолетового!)
    vec3 horizonFog = vec3(0.024, 0.032, 0.052);
    float fogD = length(vWorld - uCam);
    float f = 1.0 - exp(-fogD * 0.0038);
    col = mix(col, horizonFog, clamp(f, 0.0, 1.0));

    if (uHdr < 0.5) {
        col = col / (col + vec3(0.8));
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    outColor = vec4(col, 1.0);
}
"""

    // === 3. ШЕЙДЕР NISSAN SILVIA S15 (ДВУХСЛОЙНЫЙ GGX PBR + CLEARCOAT + TOKYO NIGHT IBL) ===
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

float ggxD(float ndh, float rough) {
    float a = max(rough * rough, 0.015);
    float a2 = a * a;
    float d = ndh * ndh * (a2 - 1.0) + 1.0;
    return a2 / (3.14159 * d * d + 0.0001);
}

// Детализированная карта отражений ночного Токио для кузова, стёкол и дисков Silvia S15
vec3 sampleTokyoIBL(vec3 refl, vec3 worldPos, int tier, float tunnelFac) {
    float ry = refl.y;
    vec3 skyZen = vec3(0.014, 0.026, 0.068);
    vec3 skyHor = vec3(0.085, 0.082, 0.115);
    vec3 ground = vec3(0.025, 0.027, 0.034);
    vec3 env = (ry >= 0.0) ? mix(skyHor, skyZen, pow(ry, 0.45)) : mix(skyHor * 0.55, ground, clamp(-ry * 3.5, 0.0, 1.0));

    if (tier == 0) return env;

    // 1. Силуэт ночного мегаполиса и огней окон по линии горизонта на бортах автомобиля
    float az = atan(refl.z, refl.x + 0.0001);
    float skylineH = 0.08 + 0.07 * sin(az * 7.0) + 0.05 * cos(az * 17.0 + 1.3);
    float inSkyline = smoothstep(skylineH + 0.04, skylineH - 0.02, ry) * smoothstep(-0.04, 0.02, ry);
    float winGrid = pow(0.5 + 0.5 * sin(az * 54.0 + worldPos.x * 0.04), 4.0) *
                    pow(0.5 + 0.5 * sin(ry * 95.0), 2.0);
    vec3 cityWinCol = mix(vec3(0.95, 0.72, 0.38), vec3(0.62, 0.84, 1.0), 0.5 + 0.5 * sin(az * 11.0));
    env += cityWinCol * inSkyline * (0.14 + 0.48 * winGrid) * (1.0 - tunnelFac * 0.8);

    // 2. Скользящие полосы верхних фонарей магистрали и тоннельных LED на капоте, крыше и стёклах
    float overhead = smoothstep(0.28, 0.90, ry);
    float lampFreq = mix(0.11, 0.28, tunnelFac);
    float streak1 = pow(0.5 + 0.5 * sin((worldPos.x * lampFreq + worldPos.z * lampFreq) + refl.x * 2.6), 14.0);
    float streak2 = pow(0.5 + 0.5 * cos((worldPos.z * lampFreq * 0.8 - worldPos.x * lampFreq * 0.8) + refl.z * 2.4), 16.0);
    float stripStrength = (tier >= 3) ? 0.88 : 0.60;
    env += vec3(1.0, 0.82, 0.52) * overhead * (streak1 + streak2 * 0.55) * stripStrength;

    // 3. Дополнительные боковые цветные акценты города на HIGH / ULTRA
    if (tier >= 2) {
        float sideBand = exp(-abs(ry - 0.10) * 18.0);
        float accent = pow(0.5 + 0.5 * sin(az * 9.0 + worldPos.z * 0.03), 8.0);
        vec3 sideCol = mix(vec3(0.18, 0.78, 1.0), vec3(1.0, 0.34, 0.46), 0.5 + 0.5 * cos(az * 5.0));
        env += sideCol * sideBand * accent * 0.35 * (1.0 - tunnelFac * 0.7);
    }
    return env;
}

void main() {
    vec3 n = normalize(vNrm);
    if (!gl_FrontFacing) n = -n;
    vec3 viewDir = normalize(uCam - vWorld);

    vec4 tex = (uHasTex > 0.5) ? texture(uTex, vUv) : vec4(1.0);
    float alpha = (uIgnoreTexAlpha > 0.5) ? uOpacity : (tex.a * uOpacity);
    if (uAlphaMode == 1 && alpha < uAlphaCutoff) discard;

    vec3 albedo = uBaseColor * pow(max(tex.rgb, vec3(0.0)), vec3(1.92));
    float rough = clamp(uRoughness, 0.05, 0.95);
    float ndv = max(dot(n, viewDir), 0.001);

    // Schlick Fresnel для базы (металл/диэлектрик) и отдельного слоя лака (clearcoat)
    vec3 f0 = mix(vec3(0.04), albedo, uMetallic);
    float fresPow = pow(1.0 - ndv, 4.2);
    vec3 fresnel = f0 + (vec3(1.0) - f0) * fresPow;

    float openSky = 1.0 - uTunnelFactor * 0.65;
    float hemi = 0.5 + 0.5 * n.y;
    vec3 amb = mix(vec3(0.055, 0.060, 0.082), vec3(0.145, 0.168, 0.245), hemi) * openSky;
    amb += vec3(0.065, 0.056, 0.044) * uTunnelFactor;
    vec3 moon = normalize(vec3(-0.32, 0.36, 0.87));
    float dif = max(dot(n, moon), 0.0) * 0.30 * openSky;
    vec3 diffLight = amb + vec3(0.72, 0.84, 1.0) * dif;
    vec3 specTotal = vec3(0.0);

    // Отражения окружающей среды Токио (усиливаются на HIGH/ULTRA)
    vec3 refl = reflect(-viewDir, n);
    vec3 envCol = sampleTokyoIBL(refl, vWorld, uQualityTier, uTunnelFactor);
    float envRoughAtt = 1.0 - rough * 0.72;
    specTotal += envCol * fresnel * envRoughAtt * (0.68 + 0.95 * uMetallic);

    if (uClearcoat > 0.05) {
        float ccFres = 0.045 + 0.955 * pow(1.0 - ndv, 4.8);
        float ccGain = (uQualityTier >= 3) ? 1.55 : 1.25;
        specTotal += envCol * ccFres * uClearcoat * ccGain;
    }

    // 4 / 6 / 8 ближайших фонарей магистрали и тоннельных LED (двухлепестковый GGX + Clearcoat)
    for (int i = 0; i < 8; i++) {
        if (i >= uLampCount) break;
        vec3 toL = uLamps[i] - vWorld;
        float d2 = dot(toL, toL);
        float att = 1.0 / (1.0 + d2 * 0.0048);
        vec3 lDir = toL * inversesqrt(max(d2, 0.01));
        float ndl = max(dot(n, lDir), 0.0);
        vec3 lCol = uLampCols[i];
        diffLight += lCol * ndl * att * 1.28;

        if (ndl > 0.0) {
            vec3 hDir = normalize(lDir + viewDir);
            float ndh = max(dot(n, hDir), 0.0);
            float dTerm = ggxD(ndh, rough);
            specTotal += lCol * fresnel * dTerm * ndl * att * 0.30;

            if (uClearcoat > 0.05) {
                float dCc = ggxD(ndh, 0.065);
                specTotal += lCol * dCc * ndl * att * uClearcoat * 0.16;
            }
        }
    }

    // 0 / 2 / 4 ближайших неоновых вывески (цветные рефлексы на кузове, стёклах и дисках)
    for (int i = 0; i < 4; i++) {
        if (i >= uNeonCount) break;
        vec3 toN = uNeonPos[i] - vWorld;
        float d2 = dot(toN, toN);
        float att = 1.0 / (1.0 + d2 * 0.0024);
        vec3 nDir = toN * inversesqrt(max(d2, 0.01));
        float ndl = max(dot(n, nDir), 0.0);
        diffLight += uNeonCol[i] * ndl * att * 0.45;
        if (ndl > 0.0) {
            vec3 hN = normalize(nDir + viewDir);
            float dN = ggxD(max(dot(n, hN), 0.0), max(rough, 0.13));
            specTotal += uNeonCol[i] * (fresnel + vec3(0.09 * uClearcoat)) * dN * ndl * att * 0.24;
        }
    }

    vec3 diffusePart = albedo * (1.0 - uMetallic * 0.70) * diffLight;
    vec3 col = diffusePart + specTotal + uEmissive;

    vec3 horizonFog = vec3(0.024, 0.032, 0.052);
    float fogD = length(vWorld - uCam);
    float f = 1.0 - exp(-fogD * 0.0038);
    col = mix(col, horizonFog, clamp(f, 0.0, 1.0));

    if (uHdr < 0.5) {
        col = col / (col + vec3(0.8));
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    float finalAlpha = (uAlphaMode == 2) ? clamp(alpha + fresPow * 0.46, 0.22, 0.94) : 1.0;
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
        GLES30.glClearColor(0.015f, 0.020f, 0.036f, 1f)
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

        // 2. Город и дорога
        worldProg = linkProgram(worldVS, worldFS)
        wVP = GLES30.glGetUniformLocation(worldProg, "uVP")
        wCam = GLES30.glGetUniformLocation(worldProg, "uCam")
        wTime = GLES30.glGetUniformLocation(worldProg, "uTime")
        wMatType = GLES30.glGetUniformLocation(worldProg, "uMatType")
        wAlbedo = GLES30.glGetUniformLocation(worldProg, "uAlbedo")
        wAux = GLES30.glGetUniformLocation(worldProg, "uAux")
        wWetEnabled = GLES30.glGetUniformLocation(worldProg, "uWetEnabled")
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

        // 3. Модель Nissan Silvia S15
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
        mHdr = GLES30.glGetUniformLocation(modelProg, "uHdr")

        postProcessor.init(::linkProgram)
        driftEffects.init(::linkProgram)

        texManager.init()
        val initTier = GraphicsSettings.quality.texResolutionTier
        cityTextures = CityTextures(texManager, initTier)
        activeTexTier = initTier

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

        sound.start()
        startNs = System.nanoTime()
        last = startNs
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
            WorldMaterialType.ROAD -> { albTex = ct.roadAlbedo; auxTex = ct.roadWetBump }
            WorldMaterialType.CONCRETE -> { albTex = ct.concreteAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.TUNNEL_WALL -> { albTex = ct.tunnelWallAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.GLASS_TOWER -> { albTex = ct.glassFacadeAlbedo; auxTex = ct.glassFacadeEmissive }
            WorldMaterialType.COMMERCIAL_TOWER -> { albTex = ct.commercialFacadeAlbedo; auxTex = ct.commercialFacadeEmissive }
            WorldMaterialType.RESIDENTIAL_TOWER -> { albTex = ct.residentialFacadeAlbedo; auxTex = ct.residentialFacadeEmissive }
            WorldMaterialType.TECH_TOWER -> { albTex = ct.techFacadeAlbedo; auxTex = ct.techFacadeEmissive }
            WorldMaterialType.SHOWA_BLOCK -> { albTex = ct.showaFacadeAlbedo; auxTex = ct.showaFacadeEmissive }
            WorldMaterialType.NEON_SIGN -> { albTex = ct.neonSignAtlas; auxTex = texManager.blackTexId }
            WorldMaterialType.GANTRY_SIGN -> { albTex = ct.gantrySignAtlas; auxTex = texManager.blackTexId }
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
        GLES30.glUniform1f(wWetEnabled, if (quality.wetReflections) 1f else 0f)
        GLES30.glUniform1f(wHdr, if (usePost) 1f else 0f)
        GLES30.glUniform1f(wTunnelFactor, tunnelFac)
        GLES30.glUniform1i(wLampCount, quality.activeLamps)
        GLES30.glUniform1i(wNeonCount, quality.activeNeons)
        GLES30.glUniform3fv(wLamps, 8, lampPosBuf, 0)
        GLES30.glUniform3fv(wLampCols, 8, lampColBuf, 0)
        GLES30.glUniform3fv(wNeonPos, 4, neonPosBuf, 0)
        GLES30.glUniform3fv(wNeonCol, 4, neonColBuf, 0)

        val headY = 0.59f + car.y
        GLES30.glUniform3f(wHeadL, car.x + fx * 2.05f + lx * 0.56f, headY, car.z + fz * 2.05f + lz * 0.56f)
        GLES30.glUniform3f(wHeadR, car.x + fx * 2.05f - lx * 0.56f, headY, car.z + fz * 2.05f - lz * 0.56f)
        val dl = sqrt(fx * fx + 0.08f * 0.08f + fz * fz)
        GLES30.glUniform3f(wHeadDir, fx / dl, -0.08f / dl, fz / dl)

        GLES30.glUniform3f(wTailPos, car.x - fx * 2.25f, 0.72f + car.y, car.z - fz * 2.25f)
        GLES30.glUniform1f(wBrake, if (car.isBraking) 1f else 0f)
        GLES30.glUniform1f(wReverse, if (car.isReversing) 1f else 0f)

        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)

        bindWorldMaterial(WorldMaterialType.CONCRETE, ct)
        world.groundMesh.draw()

        var lastMatId = -1
        val drawDet = quality.drawDetailProps
        for (ci in 0 until world.chunks.size) {
            val chunk = world.chunks[ci]
            if (!frustum.isAabbVisible(chunk.aabb)) continue
            val batches = chunk.batches
            for (bi in 0 until batches.size) {
                val b = batches[bi]
                if (b.isDetailOnly && !drawDet) continue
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

            part.mesh.draw()
        }

        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = min((now - last) / 1e9f, 0.05f)
        val elapsed = (now - startNs) / 1e9f
        last = now

        val quality = GraphicsSettings.quality

        // Живое переключение разрешения текстур и bloom-буфера при смене профиля LOW / MED / HIGH / ULTRA
        if (quality.texResolutionTier != activeTexTier) {
            cityTextures?.release()
            cityTextures = CityTextures(texManager, quality.texResolutionTier)
            activeTexTier = quality.texResolutionTier
        }
        if (quality.bloomEnabled) {
            postProcessor.resize(surfaceW, surfaceH, quality.bloomHalfRes)
        }

        if (Input.reset) {
            car.reset()
            driftEffects.reset()
            camH = car.h
            camLatOffset = 0f
            Input.reset = false
        }
        var rem = dt
        while (rem > 0f) {
            val s = min(rem, 1f / 120f)
            car.update(s)
            rem -= s
        }

        driftEffects.update(dt, car.physics, quality)

        sound.speed = car.speed
        sound.slip = car.slip
        sound.gas = Input.gas || car.reverseThrottle > 0.05f
        sound.engineRpm = car.rpm
        sound.gear = car.gear

        carAssembly?.syncFromPhysics(car.physics, car.isBraking, car.isReversing, headlightsOn = true)

        val targetH = if (car.forwardSpeed > 4.5f) {
            val velH = atan2(car.vx, car.vz)
            val diff = atan2(sin(velH - car.h), cos(velH - car.h))
            car.h + diff * 0.44f
        } else car.h
        val dh = targetH - camH
        camH += atan2(sin(dh), cos(dh)) * min(1f, dt * 5.4f)

        val targetLatSway = (car.physics.lateralSpeed * 0.045f).coerceIn(-0.65f, 0.65f)
        camLatOffset += (targetLatSway - camLatOffset) * min(1f, dt * 4.5f)

        val speedNorm = ((car.speed - 22f) / 36f).coerceIn(0f, 1f)
        val speedShake = if (quality.speedFx && car.speed > 34f) {
            sin(elapsed * 42f) * 0.013f * speedNorm
        } else 0f

        val cfx = sin(camH)
        val cfz = cos(camH)
        val clx = cfz
        val clz = -cfx

        val camDist = 6.30f + speedNorm * 0.65f
        val ex = car.x - cfx * camDist + clx * camLatOffset
        val ey = 2.15f - speedNorm * 0.14f + speedShake
        val ez = car.z - cfz * camDist + clz * camLatOffset
        val tx = car.x + cfx * 5.8f
        val ty = 0.96f + speedShake * 0.5f
        val tz = car.z + cfz * 5.8f

        val fov = 56f + min(car.speed * 0.28f, 18f)
        Matrix.perspectiveM(proj, 0, fov, aspect, 0.35f, 980f)
        Matrix.setLookAtM(view, 0, ex, ey, ez, tx, ty, tz, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        frustum.extractFromVP(vp)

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

        // 2. Город, мосты, тоннели и асфальт
        updateNearestLights(quality)
        val tunnelFac = car.tunnelFactor
        val ct = cityTextures
        val world = cityWorld
        if (world != null && ct != null) {
            drawWorld(world, ct, quality, usePost, tunnelFac, ex, ey, ez, elapsed)

            // 3. Следы шин и контактная тень под Silvia S15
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

        // 4. Nissan Silvia Spec-R (двухслойный GGX PBR + Clearcoat)
        val assembly = carAssembly
        if (assembly != null) {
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
            GLES30.glUniform1f(mHdr, if (usePost) 1f else 0f)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glUniform1i(mTex, 0)

            drawModelList(assembly.opaqueDrawList, transparentPass = false)
            drawModelList(assembly.transparentDrawList, transparentPass = true)
            GLES30.glBindVertexArray(0)
        }

        // 5. Объёмный дым из-под колёс и дорожная взвесь
        if (ct != null && quality.driftParticles) {
            val cFx = sin(car.h); val cFz = cos(car.h)
            driftEffects.drawSmoke(
                vp = vp,
                camRightX = rX, camRightY = 0f, camRightZ = rZ,
                camUpX = uX, camUpY = uY, camUpZ = uZ,
                tailX = car.x - cFx * 2.25f,
                tailY = 0.72f + car.y,
                tailZ = car.z - cFz * 2.25f,
                braking = car.isBraking,
                smokeTexId = ct.smokeSprite,
                hdrOutput = usePost
            )
        }

        // 6. Постобработка (контролируемый Bloom + ACES Filmic + Speed FX)
        if (usePost) {
            val speedFxAmt = if (quality.speedFx) ((car.speed - 32f) / 34f).coerceIn(0f, 1f) else 0f
            postProcessor.endSceneAndPresent(
                bloomStrength = quality.bloomStrength,
                bloomPasses = quality.bloomPasses,
                speedFx = speedFxAmt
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
    }
}

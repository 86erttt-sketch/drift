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
    private var cityWorld: CityWorld? = null
    private var carAssembly: CarAssembly? = null
    private var loadError: String? = null
    private var skyVao = 0

    // Шейдер мира (текстурированный мокрый асфальт, фасады Токио, неоновые вывески, указатели)
    private var worldProg = 0
    private var wVP = 0
    private var wCam = 0
    private var wTime = 0
    private var wMatType = 0
    private var wAlbedo = 0
    private var wAux = 0
    private var wWetEnabled = 0
    private var wHdr = 0
    private var wLamps = 0
    private var wNeonPos = 0
    private var wNeonCol = 0
    private var wHeadL = 0
    private var wHeadR = 0
    private var wHeadDir = 0
    private var wTailPos = 0
    private var wBrake = 0

    // Шейдер GLB-модели Nissan Silvia S15 (GGX PBR + Clearcoat + динамические отражения города и неона)
    private var modelProg = 0
    private var mVP = 0
    private var mModel = 0
    private var mCam = 0
    private var mLamps = 0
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

    // Шейдер процедурного ночного неба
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
    private val lampBuf = FloatArray(18)      // 6 ближайших фонарей * 3
    private val neonPosBuf = FloatArray(6)    // 2 ближайших неоновых источника * 3
    private val neonColBuf = FloatArray(6)    // 2 цвета неона * 3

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

    // === 1. ШЕЙДЕР НОЧНОГО НЕБА (ЛУНА, ЗВЕЗДЫ, ОБЛАКА, ГОРОДСКОЕ ЗАРЕВО ТОКИО) ===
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

    vec3 zenith = vec3(0.006, 0.012, 0.036);
    vec3 midSky = vec3(0.020, 0.030, 0.072);
    vec3 horizon = vec3(0.068, 0.048, 0.098);
    vec3 cityGlow = vec3(0.16, 0.078, 0.095);

    vec3 col = mix(horizon, midSky, pow(y, 0.44));
    col = mix(col, zenith, smoothstep(0.18, 0.85, y));
    col += cityGlow * exp(-y * 8.5) * 0.65;

    vec3 moonDir = normalize(vec3(-0.32, 0.36, 0.87));
    float mDot = max(dot(dir, moonDir), 0.0);
    float moonDisc = smoothstep(0.9986, 0.9993, mDot);
    float moonHalo = pow(mDot, 18.0) * 0.16 + pow(mDot, 140.0) * 0.38;
    col += vec3(0.72, 0.84, 1.0) * moonHalo + vec3(1.35, 1.40, 1.50) * moonDisc;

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

    if (y > 0.02) {
        vec2 cUv = dir.xz / (y + 0.16) * 0.65 + vec2(uTime * 0.008, uTime * 0.004);
        float cl = fbm(cUv * 2.2);
        float cloudMask = smoothstep(0.46, 0.78, cl) * smoothstep(0.02, 0.18, y);
        vec3 cloudCol = mix(vec3(0.045, 0.045, 0.088), vec3(0.15, 0.16, 0.26), pow(mDot, 4.0));
        cloudCol += vec3(0.11, 0.055, 0.065) * exp(-y * 4.2);
        col = mix(col, cloudCol, cloudMask * 0.62);
    }

    if (uHdr < 0.5) {
        col = col / (col + vec3(0.8));
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    outColor = vec4(col, 1.0);
}
"""

    // === 2. ШЕЙДЕР ТЕКСТУРИРОВАННОГО ГОРОДА И МОКРОЙ ДОРОГИ SHUTOKU ===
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

uniform vec3 uLamps[6];
uniform vec3 uNeonPos[2];
uniform vec3 uNeonCol[2];
uniform vec3 uHeadL;
uniform vec3 uHeadR;
uniform vec3 uHeadDir;
uniform vec3 uTailPos;
uniform float uBrake;

out vec4 outColor;

vec3 decodeFixtureColor(float codeU) {
    if (codeU < 0.15) return vec3(1.0, 0.78, 0.42);   // тёплый уличный фонарь
    if (codeU < 0.35) return vec3(0.92, 0.96, 1.0);   // белый LED / катафот
    if (codeU < 0.55) return vec3(1.0, 0.48, 0.08);   // янтарный шеврон / катафот
    if (codeU < 0.75) return vec3(0.14, 0.85, 1.0);   // неоновый циан
    return vec3(1.0, 0.14, 0.42);                     // токийский малиновый / маячок
}

float headlightBeam(vec3 worldPos, vec3 n, vec3 headPos, vec3 headDir) {
    vec3 toP = worldPos - headPos;
    float dist = length(toP);
    vec3 dir = toP / max(dist, 0.001);
    float dCos = dot(dir, headDir);
    float core = smoothstep(0.91, 0.985, dCos) * 1.45;
    float spill = smoothstep(0.76, 0.93, dCos) * 0.55;
    float att = clamp(1.0 - dist / 88.0, 0.0, 1.0);
    att = att * att;
    return (core + spill) * att * max(dot(n, -dir), 0.0);
}

void main() {
    vec3 n = normalize(vNrm);
    vec3 viewDir = normalize(uCam - vWorld);

    vec3 baseCol = vec3(0.1);
    vec3 emiCol = vec3(0.0);
    float specPow = 24.0;
    float specStr = 0.25;
    float wetness = 0.0;

    if (uMatType == 0) {
        // МОКРЫЙ ТЕКСТУРИРОВАННЫЙ АСФАЛЬТ SHUTOKU
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(2.0));

        // Карта влажности, микронеровностей и шероховатости в мировых координатах (без повторения узора)
        vec2 wetUv = vWorld.xz * 0.022;
        vec3 wetSample = texture(uAux, wetUv).rgb;
        wetness = wetSample.r * uWetEnabled;
        float bumpC = wetSample.g;
        float bumpX = texture(uAux, wetUv + vec2(0.004, 0.0)).g;
        float bumpZ = texture(uAux, wetUv + vec2(0.0, 0.004)).g;
        // Лёгкое возмущение нормали асфальта (меньше на зеркальных лужах, сильнее на сухом зерне)
        float bumpAmt = mix(0.22, 0.03, wetness);
        n = normalize(vec3((bumpC - bumpX) * bumpAmt, 1.0, (bumpC - bumpZ) * bumpAmt));

        // Мокрые участки темнее по альбедо, но резко отражают свет и город
        baseCol *= mix(1.0, 0.52, wetness);
        specPow = mix(18.0, 145.0, wetness);
        specStr = mix(0.24, 2.20, wetness);
    } else if (uMatType == 1) {
        // БЕТОН ОТБОЙНИКОВ, ЭСТАКАД, ОПОР И КАРКАСОВ
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(2.0)) * 0.72;
        specPow = 18.0;
        specStr = 0.18;
    } else if (uMatType == 2 || uMatType == 3 || uMatType == 4) {
        // 3 АРХИТЕКТУРНЫХ ФАСАДА ТОКИО (ALBEDO + ОТДЕЛЬНАЯ EMISSIVE КАРТА ОКОН)
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(2.0));
        if (abs(n.y) < 0.55) {
            vec3 winEmi = texture(uAux, vUv).rgb;
            vec3 winLin = pow(max(winEmi, vec3(0.0)), vec3(1.8));
            // Разная интенсивность по этажам и блокам в мировых координатах
            float blockMod = 0.78 + 0.38 * sin(vWorld.x * 0.09 + vWorld.z * 0.07 + floor(vWorld.y * 0.14));
            emiCol = winLin * blockMod * (uMatType == 2 ? 1.55 : 1.35);

            // Отражение ночного неба в тёмных стёклах небоскрёбов
            if (uMatType == 2) {
                float fres = pow(1.0 - max(dot(n, viewDir), 0.0), 2.6);
                vec3 skyRefl = mix(vec3(0.03, 0.045, 0.10), vec3(0.14, 0.08, 0.16), fres);
                baseCol = mix(baseCol, skyRefl, 0.58);
                specPow = 72.0;
                specStr = 1.15;
            } else {
                specPow = 32.0;
                specStr = 0.35;
            }
        } else {
            // Крыша здания тёмная бетонная
            baseCol = vec3(0.045, 0.048, 0.058);
            specStr = 0.12;
        }
    } else if (uMatType == 5) {
        // НЕОНОВЫЕ ВЫВЕСКИ НА ЯПОНСКОМ И АНГЛИЙСКОМ (ЯРКИЙ BLOOM-АКЦЕНТ)
        vec3 signTex = texture(uAlbedo, vUv).rgb;
        vec3 linSign = pow(max(signTex, vec3(0.0)), vec3(1.65));
        baseCol = linSign * 0.35;
        emiCol = linSign * 2.15;
        specStr = 0.25;
    } else if (uMatType == 6) {
        // ДОРОЖНЫЕ УКАЗАТЕЛИ SHUTOKU C1 (С ПОДСВЕТКОЙ СВЕРХУ)
        vec3 signTex = texture(uAlbedo, vUv).rgb;
        vec3 linSign = pow(max(signTex, vec3(0.0)), vec3(1.8));
        baseCol = linSign * 0.75;
        emiCol = linSign * 0.92;
        specStr = 0.35;
    } else if (uMatType == 7) {
        // УЛИЧНЫЕ ФОНАРИ, КАТАФОТЫ, ШЕВРОНЫ, НЕОНОВЫЕ КАРНИЗЫ
        vec3 fc = decodeFixtureColor(vUv.x);
        baseCol = fc * 0.3;
        emiCol = fc * 2.55;
    } else if (uMatType == 8) {
        // МИГАЮЩИЕ АВИАЦИОННЫЕ МАЯЧКИ НА НЕБОСКРЁБАХ
        float pulse = 0.25 + 0.75 * pow(0.5 + 0.5 * sin(uTime * 3.1 + vWorld.x * 0.07 + vWorld.z * 0.05), 4.0);
        baseCol = vec3(0.3, 0.02, 0.02);
        emiCol = vec3(2.8, 0.12, 0.08) * pulse;
    }

    // Ночной эмбиент + лунный свет
    float hemi = 0.5 + 0.5 * n.y;
    vec3 amb = mix(vec3(0.030, 0.034, 0.056), vec3(0.078, 0.092, 0.158), hemi);
    vec3 moon = normalize(vec3(-0.32, 0.36, 0.87));
    float dif = max(dot(n, moon), 0.0) * 0.20;
    vec3 light = amb + vec3(0.65, 0.78, 1.0) * dif;
    vec3 specTotal = vec3(0.0);

    // 6 ближайших уличных фонарей магистрали
    vec3 lampCol = vec3(1.0, 0.75, 0.40);
    for (int i = 0; i < 6; i++) {
        vec3 toL = uLamps[i] - vWorld;
        float d2 = dot(toL, toL);
        float att = 1.0 / (1.0 + d2 * 0.0058);
        vec3 lDir = toL * inversesqrt(max(d2, 0.01));
        float ndl = max(dot(n, lDir), 0.0);
        light += lampCol * ndl * att * 1.15;

        vec3 hDir = normalize(lDir + viewDir);
        float sp = pow(max(dot(n, hDir), 0.0), specPow);
        specTotal += lampCol * sp * att * specStr * 0.95;

        // Вытянутые влажные дорожки отражения фонарей на мокром асфальте
        if (uMatType == 0 && wetness > 0.15) {
            vec3 hWet = normalize(lDir + viewDir * vec3(1.0, 0.32, 1.0));
            float streak = pow(max(dot(n, hWet), 0.0), 42.0);
            specTotal += lampCol * streak * att * wetness * 0.65;
        }
    }

    // 2 ближайших цветных неоновых вывески (отбрасывают цветной неон на мокрый асфальт и стены!)
    for (int i = 0; i < 2; i++) {
        vec3 toN = uNeonPos[i] - vWorld;
        float d2 = dot(toN, toN);
        float att = 1.0 / (1.0 + d2 * 0.0018);
        vec3 nDir = toN * inversesqrt(max(d2, 0.01));
        float ndl = max(dot(n, nDir), 0.0);
        light += uNeonCol[i] * ndl * att * 0.42;
        if (uMatType == 0 && wetness > 0.15) {
            vec3 hN = normalize(nDir + viewDir * vec3(1.0, 0.45, 1.0));
            float spN = pow(max(dot(n, hN), 0.0), 28.0);
            specTotal += uNeonCol[i] * spN * att * wetness * 1.15;
        }
    }

    // Отражение ночного неба и зарева на лужах асфальта
    if (uMatType == 0 && wetness > 0.15) {
        float fres = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0);
        vec3 skyPuddle = mix(vec3(0.03, 0.04, 0.09), vec3(0.16, 0.085, 0.14), fres);
        specTotal += skyPuddle * wetness * (0.35 + 0.65 * fres);
    }

    // Две передние фары Silvia S15 (левая и правая)
    float headSum = headlightBeam(vWorld, n, uHeadL, uHeadDir) + headlightBeam(vWorld, n, uHeadR, uHeadDir);
    light += headSum * vec3(0.94, 0.97, 1.0) * 2.4;

    // Красный свет задних фонарей и стоп-сигналов на мокрой дороге
    vec3 toT = uTailPos - vWorld;
    float dt2 = dot(toT, toT);
    float tailAtt = 1.0 / (1.0 + dt2 * 0.14);
    float tailBoost = mix(0.85, 2.35, uBrake);
    vec3 tailDir = toT * inversesqrt(max(dt2, 0.01));
    light += vec3(1.0, 0.045, 0.03) * max(dot(n, tailDir), 0.0) * tailAtt * tailBoost;
    if (uMatType == 0 && wetness > 0.12) {
        vec3 hT = normalize(tailDir + viewDir);
        float spT = pow(max(dot(n, hT), 0.0), 32.0);
        specTotal += vec3(1.0, 0.06, 0.04) * spT * tailAtt * tailBoost * wetness * 1.6;
    }

    vec3 col = baseCol * light + specTotal + emiCol;

    // Атмосферная дымка, плавно сливающаяся с ночным горизонтом
    vec3 horizonFog = vec3(0.068, 0.048, 0.098);
    float fogD = length(vWorld - uCam);
    float f = 1.0 - exp(-fogD * 0.0044);
    col = mix(col, horizonFog, clamp(f, 0.0, 1.0));

    if (uHdr < 0.5) {
        col = col / (col + vec3(0.8));
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    outColor = vec4(col, 1.0);
}
"""

    // === 3. ШЕЙДЕР NISSAN SILVIA S15 (GGX PBR + ДВОЙНОЙ ЛАК CLEARCOAT + ОТРАЖЕНИЯ НОЧНОГО ТОКИО) ===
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
uniform vec3 uLamps[6];
uniform vec3 uNeonPos[2];
uniform vec3 uNeonCol[2];

out vec4 outColor;

// Упрощённая GGX нормальная функция распределения (чёткие реалистичные блики на кузове и дисках)
float ggxD(float ndh, float rough) {
    float a = max(rough * rough, 0.02);
    float a2 = a * a;
    float d = ndh * ndh * (a2 - 1.0) + 1.0;
    return a2 / (3.14159 * d * d + 0.0001);
}

// Процедурная ночная среда Токио для отражений на кузове, стёклах и дисках
vec3 sampleTokyoEnv(vec3 refl, vec3 worldPos) {
    float ry = refl.y;
    vec3 skyZen = vec3(0.018, 0.032, 0.085);
    vec3 skyHor = vec3(0.16, 0.10, 0.19);
    vec3 ground = vec3(0.035, 0.035, 0.048);
    vec3 env = (ry >= 0.0) ? mix(skyHor, skyZen, pow(ry, 0.48)) : mix(skyHor * 0.65, ground, clamp(-ry * 3.0, 0.0, 1.0));

    // Отражение силуэта городских огней вдоль горизонта
    float horizonBand = exp(-abs(ry - 0.05) * 14.0);
    float cityPattern = 0.5 + 0.5 * sin(atan(refl.z, refl.x + 0.0001) * 18.0 + worldPos.x * 0.03);
    env += vec3(0.28, 0.14, 0.22) * horizonBand * (0.4 + 0.6 * cityPattern);

    // Отражение пролетающих верхних полос фонарей магистрали вдоль крыши и капота
    float overhead = smoothstep(0.35, 0.92, ry);
    float streak = pow(0.5 + 0.5 * sin((worldPos.x * 0.12 + worldPos.z * 0.12) + refl.x * 3.0), 10.0);
    env += vec3(1.0, 0.78, 0.46) * overhead * streak * 0.42;
    return env;
}

void main() {
    vec3 n = normalize(vNrm);
    if (!gl_FrontFacing) n = -n;
    vec3 viewDir = normalize(uCam - vWorld);

    vec4 tex = (uHasTex > 0.5) ? texture(uTex, vUv) : vec4(1.0);
    float alpha = (uIgnoreTexAlpha > 0.5) ? uOpacity : (tex.a * uOpacity);
    if (uAlphaMode == 1 && alpha < uAlphaCutoff) discard;

    vec3 albedo = uBaseColor * pow(max(tex.rgb, vec3(0.0)), vec3(2.0));
    float rough = clamp(uRoughness, 0.05, 0.95);
    float ndv = max(dot(n, viewDir), 0.001);

    // Schlick Fresnel с базовым F0 для диэлектрика (0.04) и металла (albedo)
    vec3 f0 = mix(vec3(0.04), albedo, uMetallic);
    float fresPow = pow(1.0 - ndv, 4.0);
    vec3 fresnel = f0 + (vec3(1.0) - f0) * fresPow;

    // Ночной эмбиент + лунный свет
    float hemi = 0.5 + 0.5 * n.y;
    vec3 amb = mix(vec3(0.052, 0.058, 0.088), vec3(0.14, 0.165, 0.26), hemi);
    vec3 moon = normalize(vec3(-0.32, 0.36, 0.87));
    float dif = max(dot(n, moon), 0.0) * 0.30;
    vec3 diffLight = amb + vec3(0.70, 0.82, 1.0) * dif;
    vec3 specTotal = vec3(0.0);

    // Отражение окружения ночного Токио на краске, лаке, стекле и дисках
    vec3 refl = reflect(-viewDir, n);
    vec3 envCol = sampleTokyoEnv(refl, vWorld);
    float envRoughAtt = 1.0 - rough * 0.72;
    specTotal += envCol * fresnel * envRoughAtt * (0.55 + 0.85 * uMetallic);
    if (uClearcoat > 0.05) {
        float ccFres = 0.04 + 0.96 * pow(1.0 - ndv, 5.0);
        specTotal += envCol * ccFres * uClearcoat * 1.15;
    }

    // 6 ближайших уличных фонарей магистрали (GGX + Clearcoat блики)
    vec3 lampCol = vec3(1.0, 0.77, 0.44);
    for (int i = 0; i < 6; i++) {
        vec3 toL = uLamps[i] - vWorld;
        float d2 = dot(toL, toL);
        float att = 1.0 / (1.0 + d2 * 0.0050);
        vec3 lDir = toL * inversesqrt(max(d2, 0.01));
        float ndl = max(dot(n, lDir), 0.0);
        diffLight += lampCol * ndl * att * 1.25;

        if (ndl > 0.0) {
            vec3 hDir = normalize(lDir + viewDir);
            float ndh = max(dot(n, hDir), 0.0);
            float dTerm = ggxD(ndh, rough);
            specTotal += lampCol * fresnel * dTerm * ndl * att * 0.28;

            if (uClearcoat > 0.05) {
                float dCc = ggxD(ndh, 0.08);
                specTotal += lampCol * dCc * ndl * att * uClearcoat * 0.14;
            }
        }
    }

    // 2 ближайших неоновых вывески (дают живые цветные рефлексы на лаке Silvia!)
    for (int i = 0; i < 2; i++) {
        vec3 toN = uNeonPos[i] - vWorld;
        float d2 = dot(toN, toN);
        float att = 1.0 / (1.0 + d2 * 0.0018);
        vec3 nDir = toN * inversesqrt(max(d2, 0.01));
        float ndl = max(dot(n, nDir), 0.0);
        diffLight += uNeonCol[i] * ndl * att * 0.55;
        if (ndl > 0.0) {
            vec3 hN = normalize(nDir + viewDir);
            float dN = ggxD(max(dot(n, hN), 0.0), max(rough, 0.14));
            specTotal += uNeonCol[i] * (fresnel + vec3(0.08 * uClearcoat)) * dN * ndl * att * 0.22;
        }
    }

    vec3 diffusePart = albedo * (1.0 - uMetallic * 0.72) * diffLight;
    vec3 col = diffusePart + specTotal + uEmissive;

    vec3 horizonFog = vec3(0.068, 0.048, 0.098);
    float fogD = length(vWorld - uCam);
    float f = 1.0 - exp(-fogD * 0.0044);
    col = mix(col, horizonFog, clamp(f, 0.0, 1.0));

    if (uHdr < 0.5) {
        col = col / (col + vec3(0.8));
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    float finalAlpha = (uAlphaMode == 2) ? clamp(alpha + fresPow * 0.42, 0.20, 0.94) : 1.0;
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
        GLES30.glClearColor(0.02f, 0.024f, 0.048f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        // 1. Шейдер неба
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

        // 2. Шейдер города и мокрой дороги
        worldProg = linkProgram(worldVS, worldFS)
        wVP = GLES30.glGetUniformLocation(worldProg, "uVP")
        wCam = GLES30.glGetUniformLocation(worldProg, "uCam")
        wTime = GLES30.glGetUniformLocation(worldProg, "uTime")
        wMatType = GLES30.glGetUniformLocation(worldProg, "uMatType")
        wAlbedo = GLES30.glGetUniformLocation(worldProg, "uAlbedo")
        wAux = GLES30.glGetUniformLocation(worldProg, "uAux")
        wWetEnabled = GLES30.glGetUniformLocation(worldProg, "uWetEnabled")
        wHdr = GLES30.glGetUniformLocation(worldProg, "uHdr")
        wLamps = GLES30.glGetUniformLocation(worldProg, "uLamps")
        wNeonPos = GLES30.glGetUniformLocation(worldProg, "uNeonPos")
        wNeonCol = GLES30.glGetUniformLocation(worldProg, "uNeonCol")
        wHeadL = GLES30.glGetUniformLocation(worldProg, "uHeadL")
        wHeadR = GLES30.glGetUniformLocation(worldProg, "uHeadR")
        wHeadDir = GLES30.glGetUniformLocation(worldProg, "uHeadDir")
        wTailPos = GLES30.glGetUniformLocation(worldProg, "uTailPos")
        wBrake = GLES30.glGetUniformLocation(worldProg, "uBrake")

        // 3. Шейдер GLB-модели Nissan Silvia S15
        modelProg = linkProgram(modelVS, modelFS)
        mVP = GLES30.glGetUniformLocation(modelProg, "uVP")
        mModel = GLES30.glGetUniformLocation(modelProg, "uModel")
        mCam = GLES30.glGetUniformLocation(modelProg, "uCam")
        mLamps = GLES30.glGetUniformLocation(modelProg, "uLamps")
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

        // 4. Постобработка и эффекты дрифта
        postProcessor.init(::linkProgram)
        driftEffects.init(::linkProgram)

        // 5. Текстуры, чанковый ночной Токио и загрузка Silvia S15 GLB
        texManager.init()
        cityTextures = CityTextures(texManager)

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
        postProcessor.resize(surfaceW, surfaceH)
    }

    private fun fmt(t: Float): String {
        val m = (t / 60f).toInt()
        val s = t - m * 60f
        return String.format(Locale.US, "%d:%04.1f", m, s)
    }

    private fun updateNearestLights() {
        // 6 ближайших уличных фонарей магистрали
        val base = (car.nearestIdx / 12) * 12
        val offsets = intArrayOf(-24, -12, 0, 12, 24, 36)
        for (k in 0 until 6) {
            val idx = ((base + offsets[k]) % track.n + track.n) % track.n
            val side = if ((idx / 12) % 2 == 0) 1f else -1f
            lampBuf[k * 3] = track.cx[idx] + track.lx(idx) * side * (track.half - 1.9f)
            lampBuf[k * 3 + 1] = 8.4f
            lampBuf[k * 3 + 2] = track.cz[idx] + track.lz(idx) * side * (track.half - 1.9f)
        }

        // 2 ближайших неоновых вывески для динамических цветных отражений на мокром асфальте и кузове
        val lights = cityWorld?.neonLights
        if (lights == null || lights.isEmpty()) return
        var best0 = -1; var d0 = Float.MAX_VALUE
        var best1 = -1; var d1 = Float.MAX_VALUE
        val px = car.x; val pz = car.z
        for (i in 0 until lights.size) {
            val nl = lights[i]
            val dx = nl.x - px; val dz = nl.z - pz
            val d2 = dx * dx + dz * dz
            if (d2 < d0) {
                d1 = d0; best1 = best0
                d0 = d2; best0 = i
            } else if (d2 < d1) {
                d1 = d2; best1 = i
            }
        }
        val picks = intArrayOf(best0, if (best1 >= 0) best1 else best0)
        for (k in 0 until 2) {
            val idx = picks[k]
            if (idx >= 0) {
                val nl = lights[idx]
                neonPosBuf[k * 3] = nl.x; neonPosBuf[k * 3 + 1] = nl.y; neonPosBuf[k * 3 + 2] = nl.z
                neonColBuf[k * 3] = nl.r; neonColBuf[k * 3 + 1] = nl.g; neonColBuf[k * 3 + 2] = nl.b
            }
        }
    }

    private fun bindWorldMaterial(matType: WorldMaterialType, ct: CityTextures) {
        GLES30.glUniform1i(wMatType, matType.id)
        val albTex: Int
        val auxTex: Int
        when (matType) {
            WorldMaterialType.ROAD -> { albTex = ct.roadAlbedo; auxTex = ct.roadWetBump }
            WorldMaterialType.CONCRETE -> { albTex = ct.concreteAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.GLASS_TOWER -> { albTex = ct.glassFacadeAlbedo; auxTex = ct.glassFacadeEmissive }
            WorldMaterialType.COMMERCIAL_TOWER -> { albTex = ct.commercialFacadeAlbedo; auxTex = ct.commercialFacadeEmissive }
            WorldMaterialType.RESIDENTIAL_TOWER -> { albTex = ct.residentialFacadeAlbedo; auxTex = ct.residentialFacadeEmissive }
            WorldMaterialType.NEON_SIGN -> { albTex = ct.neonSignAtlas; auxTex = texManager.blackTexId }
            WorldMaterialType.GANTRY_SIGN -> { albTex = ct.gantrySignAtlas; auxTex = texManager.blackTexId }
            else -> { albTex = texManager.whiteTexId; auxTex = texManager.blackTexId }
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, albTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, auxTex)
    }

    private fun drawWorld(world: CityWorld, ct: CityTextures, quality: QualityLevel, usePost: Boolean, ex: Float, ey: Float, ez: Float, elapsed: Float) {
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
        GLES30.glUniform3fv(wLamps, 6, lampBuf, 0)
        GLES30.glUniform3fv(wNeonPos, 2, neonPosBuf, 0)
        GLES30.glUniform3fv(wNeonCol, 2, neonColBuf, 0)

        // Точные мировые координаты левой и правой фар Silvia S15
        val headY = 0.59f + car.y
        GLES30.glUniform3f(wHeadL, car.x + fx * 2.05f + lx * 0.56f, headY, car.z + fz * 2.05f + lz * 0.56f)
        GLES30.glUniform3f(wHeadR, car.x + fx * 2.05f - lx * 0.56f, headY, car.z + fz * 2.05f - lz * 0.56f)
        val dl = sqrt(fx * fx + 0.08f * 0.08f + fz * fz)
        GLES30.glUniform3f(wHeadDir, fx / dl, -0.08f / dl, fz / dl)

        GLES30.glUniform3f(wTailPos, car.x - fx * 2.25f, 0.72f + car.y, car.z - fz * 2.25f)
        GLES30.glUniform1f(wBrake, if (car.isBraking) 1f else 0f)

        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)

        // 1. Тёмная городская подложка
        bindWorldMaterial(WorldMaterialType.CONCRETE, ct)
        world.groundMesh.draw()

        // 2. Сектора города с Frustum Culling (пропускаем невидимые сектора и батчи!)
        var lastMatId = -1
        for (ci in 0 until world.chunks.size) {
            val chunk = world.chunks[ci]
            if (!frustum.isAabbVisible(chunk.aabb)) continue
            val batches = chunk.batches
            for (bi in 0 until batches.size) {
                val b = batches[bi]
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

        // Обновление визуальных эффектов дрифта строго от реальных параметров колёс
        driftEffects.update(dt, car.physics, quality)

        // Синхронизация звука и графа сцены Silvia S15
        sound.speed = car.speed
        sound.slip = car.slip
        sound.gas = Input.gas || car.reverseThrottle > 0.05f
        sound.engineRpm = car.rpm
        sound.gear = car.gear

        carAssembly?.syncFromPhysics(car.physics, car.isBraking, headlightsOn = true)

        // Динамическая камера: сопровождение в дрифте + лёгкий сдвиг от бокового ускорения + ощущение скорости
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
            sin(elapsed * 42f) * 0.014f * speedNorm
        } else 0f

        val cfx = sin(camH)
        val cfz = cos(camH)
        val clx = cfz
        val clz = -cfx

        val camDist = 6.35f + speedNorm * 0.65f
        val ex = car.x - cfx * camDist + clx * camLatOffset
        val ey = 2.18f - speedNorm * 0.14f + speedShake
        val ez = car.z - cfz * camDist + clz * camLatOffset
        val tx = car.x + cfx * 5.8f
        val ty = 0.96f + speedShake * 0.5f
        val tz = car.z + cfz * 5.8f

        val fov = 56f + min(car.speed * 0.28f, 18f)
        Matrix.perspectiveM(proj, 0, fov, aspect, 0.35f, 950f)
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

        // Базис камеры (для неба и billboard-спрайтов дыма)
        var fwdX = tx - ex; var fwdY = ty - ey; var fwdZ = tz - ez
        val fLen = sqrt(fwdX * fwdX + fwdY * fwdY + fwdZ * fwdZ)
        fwdX /= fLen; fwdY /= fLen; fwdZ /= fLen
        var rX = -fwdZ; var rZ = fwdX
        val rLen = sqrt(rX * rX + rZ * rZ)
        rX /= rLen; rZ /= rLen
        val uX = -rZ * fwdY
        val uY = rZ * fwdX - rX * fwdZ
        val uZ = rX * fwdY

        // 1. Процедурное ночное небо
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

        // 2. Город и мокрое шоссе Shutoku
        updateNearestLights()
        val ct = cityTextures
        val world = cityWorld
        if (world != null && ct != null) {
            drawWorld(world, ct, quality, usePost, ex, ey, ez, elapsed)

            // 3. Следы шин и мягкая контактная тень под Silvia S15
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

        // 4. Nissan Silvia Spec-R (непрозрачные детали + тонированные стёкла/линзы)
        val assembly = carAssembly
        if (assembly != null) {
            GLES30.glUseProgram(modelProg)
            GLES30.glUniformMatrix4fv(mVP, 1, false, vp, 0)
            GLES30.glUniform3f(mCam, ex, ey, ez)
            GLES30.glUniform3fv(mLamps, 6, lampBuf, 0)
            GLES30.glUniform3fv(mNeonPos, 2, neonPosBuf, 0)
            GLES30.glUniform3fv(mNeonCol, 2, neonColBuf, 0)
            GLES30.glUniform1f(mHdr, if (usePost) 1f else 0f)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glUniform1i(mTex, 0)

            drawModelList(assembly.opaqueDrawList, transparentPass = false)
            drawModelList(assembly.transparentDrawList, transparentPass = true)
            GLES30.glBindVertexArray(0)
        }

        // 5. Дым из-под колёс и дорожная взвесь (поверх непрозрачных и после машины)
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

        // 6. Постобработка (Bloom + ACES Filmic + Speed FX)
        if (usePost) {
            val speedFxAmt = if (quality.speedFx) ((car.speed - 32f) / 34f).coerceIn(0f, 1f) else 0f
            postProcessor.endSceneAndPresent(bloomStrength = 0.56f, speedFx = speedFxAmt)
        }

        val err = loadError
        hud = if (err != null) {
            err
        } else {
            val driftDeg = abs(car.driftAngleDeg).toInt()
            val driftTag = if (driftDeg >= 10) "  УГОЛ ${driftDeg}°" else ""
            val gearStr = if (car.isReversing || car.gear == 0) "R" else "G${car.gear}"
            String.format(
                Locale.US, "%3d km/h  %s%s   КРУГ %d   %s   ЛУЧШИЙ %s",
                (car.speed * 3.6f).toInt(), gearStr, driftTag, car.lap,
                fmt(car.lapTime), if (car.best > 0f) fmt(car.best) else "--"
            )
        }
    }
}

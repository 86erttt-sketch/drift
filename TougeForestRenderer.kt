package com.example.shutoku

import android.content.res.AssetManager
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Профессиональный инстансированный рендерер хвойного леса для карты Touge (OpenGL ES 3.0):
 * - Загружает реальную 3D-модель `pine_trees_pack_lowpoly_game_ready_lods.glb` (15 вариантов сосен:
 *   3 large, 3 big, 3 medium, 3 small, 3 sapling; каждый вариант с 4 уровнями LOD0 / LOD1 / LOD2 / Billboard_LOD3)
 * - Пропускает выставочные вспомогательные меши (Back / Ref_plane) и неиспользуемые текстуры
 * - Использует аппаратный GPU Instancing (`glDrawElementsInstanced` + `glVertexAttribDivisor`)
 * - Строго 1 уровень LOD на каждое дерево в зависимости от дистанции + frustum culling по ограничивающей сфере
 * - Отбрасывает реальные тени сосен в карту теней и получает свет фар, горных фонарей, заката и объёмный туман
 */
class TougeForestRenderer {
    companion object {
        private const val PINE_GLB_ASSET = "pine_trees_pack_lowpoly_game_ready_lods.glb"
        private const val MAX_BATCH_INSTANCES = 2048
        private const val FLOATS_PER_INST = 8 // vec4(x,y,z,scale) + vec4(cosYaw,sinYaw,tint,0)

        private const val CLASS_LARGE = 0
        private const val CLASS_BIG = 1
        private const val CLASS_MEDIUM = 2
        private const val CLASS_SMALL = 3
        private const val CLASS_SAPLING = 4
    }

    private class PineSubMesh(
        val vao: Int,
        val vbo: Int,
        val ibo: Int,
        val indexCount: Int,
        val albedoTexId: Int,
        val normalTexId: Int,
        val mrTexId: Int,
        val isFoliage: Boolean,
        val isBillboard: Boolean,
        val doubleSided: Boolean,
        val alphaCutoff: Float
    ) {
        fun release() {
            if (vao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
            if (vbo != 0 || ibo != 0) GLES30.glDeleteBuffers(2, intArrayOf(vbo, ibo), 0)
        }
    }

    private class PineVariant(
        val name: String,
        val sizeClass: Int,
        val heightM: Float,
        val radiusM: Float,
        // lods[0]=LOD0, lods[1]=LOD1, lods[2]=LOD2, lods[3]=Billboard_LOD3
        val lods: Array<List<PineSubMesh>>
    )

    private class TreePlacement(
        val variantIdx: Int,
        val sizeClass: Int,
        val x: Float,
        val y: Float,
        val z: Float,
        val scale: Float,
        val cosYaw: Float,
        val sinYaw: Float,
        val tint: Float,
        val cullCenterY: Float,
        val cullRadius: Float
    )

    private var forestProg = 0
    private var uVP = 0
    private var uCam = 0
    private var uTime = 0
    private var uTex = 0
    private var uNormalTex = 0
    private var uMrTex = 0
    private var uHasNormal = 0
    private var uHasMr = 0
    private var uAlphaCutoff = 0
    private var uIsFoliage = 0
    private var uIsBillboard = 0
    private var uQualityTier = 0
    private var uTunnelFactor = 0
    private var uLampCount = 0
    private var uLamps = 0
    private var uLampCols = 0
    private var uHeadL = 0
    private var uHeadR = 0
    private var uHeadDir = 0
    private var uHeadLeft = 0
    private var uLightVP = 0
    private var uShadowMap = 0
    private var uShadowEnabled = 0
    private var uShadowTexel = 0
    private var uShadowPcfMode = 0
    private var uHdr = 0
    private var uExposure = 0
    private var uContrast = 0

    private var shadowProg = 0
    private var uShLightVP = 0
    private var uShTex = 0
    private var uShAlphaCutoff = 0

    private var instanceVbo = 0
    private val instUploadArray = FloatArray(MAX_BATCH_INSTANCES * FLOATS_PER_INST)
    private val instUploadBuf: FloatBuffer = ByteBuffer
        .allocateDirect(MAX_BATCH_INSTANCES * FLOATS_PER_INST * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private val variants = ArrayList<PineVariant>(15)
    private val ownedTexIds = ArrayList<Int>(40)
    private val placements = ArrayList<TreePlacement>(2600)

    // Буферы видимых инстансов на текущий кадр: bucket = variantIdx * 4 + lod (до 60 корзин, 0 аллокаций в кадре!)
    private var bucketData: Array<FloatArray> = emptyArray()
    private var bucketCounts: IntArray = IntArray(0)
    private var shadowBucketData: Array<FloatArray> = emptyArray()
    private var shadowBucketCounts: IntArray = IntArray(0)

    var loaded: Boolean = false
        private set
    var totalTreeCount: Int = 0
        private set
    var lastVisibleTrees: Int = 0
        private set
    private var loadedTexTier: Int = -1
    private var placementsTrackHash: Int = 0

    private val forestVS = """#version 300 es
uniform mat4 uVP;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
layout(location = 2) in vec2 aUv;
layout(location = 3) in vec4 aInstPosScale; // xyz = world pos, w = uniform scale
layout(location = 4) in vec4 aInstRotTint;  // x = cosYaw, y = sinYaw, z = color tint
out vec3 vWorld;
out vec3 vNrm;
out vec2 vUv;
out float vTint;
out float vHeightFrac;
void main() {
    float c = aInstRotTint.x;
    float s = aInstRotTint.y;
    float sc = aInstPosScale.w;
    vec3 p = vec3(
        (aPos.x * c + aPos.z * s) * sc,
        aPos.y * sc,
        (-aPos.x * s + aPos.z * c) * sc
    );
    vec3 w = aInstPosScale.xyz + p;
    vWorld = w;
    vNrm = vec3(
        aNrm.x * c + aNrm.z * s,
        aNrm.y,
        -aNrm.x * s + aNrm.z * c
    );
    vUv = aUv;
    vTint = aInstRotTint.z;
    vHeightFrac = clamp(aPos.y / 14.0, 0.0, 1.0);
    gl_Position = uVP * vec4(w, 1.0);
}
"""

    private val forestFS = """#version 300 es
precision highp float;
in vec3 vWorld;
in vec3 vNrm;
in vec2 vUv;
in float vTint;
in float vHeightFrac;

uniform vec3 uCam;
uniform float uTime;
uniform sampler2D uTex;
uniform sampler2D uNormalTex;
uniform sampler2D uMrTex;
uniform float uHasNormal;
uniform float uHasMr;
uniform float uAlphaCutoff;
uniform float uIsFoliage;
uniform float uIsBillboard;
uniform int uQualityTier;
uniform float uTunnelFactor;

uniform int uLampCount;
uniform vec3 uLamps[8];
uniform vec3 uLampCols[8];
uniform vec3 uHeadL;
uniform vec3 uHeadR;
uniform vec3 uHeadDir;
uniform vec3 uHeadLeft;

uniform mat4 uLightVP;
uniform highp sampler2DShadow uShadowMap;
uniform float uShadowEnabled;
uniform float uShadowTexel;
uniform int uShadowPcfMode;

uniform float uHdr;
uniform float uExposure;
uniform float uContrast;

out vec4 outColor;

const vec3 SUN_DIR = vec3(-0.360704, 0.721408, 0.591154);
const vec3 SUNSET_DIR = vec3(-0.562250, 0.200804, 0.803215);

vec3 applyPineNormal(vec3 geomN, vec3 worldPos, vec2 uv) {
    vec3 dp1 = dFdx(worldPos);
    vec3 dp2 = dFdy(worldPos);
    vec2 duv1 = dFdx(uv);
    vec2 duv2 = dFdy(uv);
    vec3 dp2perp = cross(dp2, geomN);
    vec3 dp1perp = cross(geomN, dp1);
    vec3 T = dp2perp * duv1.x + dp1perp * duv2.x;
    vec3 B = dp2perp * duv1.y + dp1perp * duv2.y;
    float invMax = max(dot(T, T), dot(B, B));
    if (invMax < 1e-8) return geomN;
    float s = inversesqrt(invMax);
    mat3 tbn = mat3(T * s, B * s, geomN);
    vec3 mapN = texture(uNormalTex, uv).xyz * 2.0 - 1.0;
    mapN.xy *= (uIsBillboard > 0.5) ? 0.62 : 0.96;
    float lenSq = dot(mapN, mapN);
    if (lenSq < 1e-5) return geomN;
    return normalize(tbn * (mapN * inversesqrt(lenSq)));
}

float pineHeadlight(vec3 worldPos, vec3 n, vec3 headPos, vec3 headFwd, vec3 headLeft, bool foliage) {
    vec3 toP = worldPos - headPos;
    float fwd = dot(toP, headFwd);
    if (fwd <= 0.35) return 0.0;
    float d2 = dot(toP, toP);
    if (d2 > 5476.0) return 0.0;
    float dist = sqrt(d2);
    float latTan = dot(toP, headLeft) / fwd;
    float vertTan = toP.y / fwd;
    float cutoffY = 0.04 + 0.05 * smoothstep(-0.06, 0.18, latTan);
    float topCutoff = 1.0 - smoothstep(cutoffY - 0.04, cutoffY + 0.14, vertTan);
    if (topCutoff <= 0.001) return 0.0;
    float coreH = 1.0 - smoothstep(0.08, 0.42, abs(latTan));
    float wideH = 1.0 - smoothstep(0.20, 0.85, abs(latTan));
    float rangeFade = smoothstep(74.0, 16.0, dist);
    float att = rangeFade / (1.45 + dist * 0.050 + dist * dist * 0.0016);
    vec3 dir = toP / max(dist, 0.001);
    float ndl = foliage ? (0.45 + 0.55 * abs(dot(n, -dir))) : max(dot(n, -dir), 0.0);
    return (coreH * 0.90 + wideH * 0.45) * topCutoff * att * ndl;
}

float calcPineShadow(vec3 worldPos, vec3 n) {
    if (uShadowEnabled < 0.5 || uShadowPcfMode <= 0 || uIsBillboard > 0.5) return 1.0;
    vec4 ls = uLightVP * vec4(worldPos + n * 0.06, 1.0);
    vec3 proj = ls.xyz / max(ls.w, 0.0001) * 0.5 + 0.5;
    if (proj.z > 0.998 || proj.x < 0.02 || proj.x > 0.98 || proj.y < 0.02 || proj.y > 0.98) return 1.0;
    float refZ = proj.z - 0.0014;
    return texture(uShadowMap, vec3(proj.xy, refZ));
}

void main() {
    vec4 tex = texture(uTex, vUv);
    if (uAlphaCutoff > 0.01 && tex.a < uAlphaCutoff) discard;

    vec3 toCam = uCam - vWorld;
    float camDist = length(toCam);
    vec3 viewDir = toCam / max(camDist, 0.0001);

    vec3 n = normalize(vNrm);
    if (!gl_FrontFacing) n = -n;
    // Нормаль-маппинг (с dFdx/dFdy) только на ближних 3D-деревьях (< 48м) — экономит огромный объём ALU и памяти!
    if (uHasNormal > 0.5 && uIsBillboard < 0.5 && uQualityTier >= 2 && camDist < 48.0) {
        n = applyPineNormal(n, vWorld, vUv);
    }

    vec3 albLin = pow(max(tex.rgb, vec3(0.0)), vec3(2.2));
    if (uIsFoliage > 0.5) {
        albLin *= vec3(0.66, 0.88, 0.86) * vTint;
    } else {
        albLin *= vec3(0.90, 0.84, 0.80) * vTint;
    }

    float ao = 1.0;
    float rough = (uIsFoliage > 0.5) ? 0.82 : 0.88;
    if (uHasMr > 0.5 && uIsBillboard < 0.5 && camDist < 50.0) {
        vec3 mr = texture(uMrTex, vUv).rgb;
        ao = mix(0.62, 1.0, mr.r);
        rough = clamp(mr.g * 0.95, 0.48, 0.96);
    }
    // Естественное затемнение нижней части кроны внутри густого леса
    ao *= (0.64 + 0.36 * vHeightFrac);

    float shadowFac = calcPineShadow(vWorld, n);
    float openSky = 1.0 - uTunnelFactor * 0.75;
    float hemi = 0.5 + 0.5 * n.y;
    bool foliage = (uIsFoliage > 0.5);

    // Согласованное сумеречное освещение перевала Touge (холодный сине-серый свод + тёплый отсвет заката на макушках)
    // Густая холодная хвоя: низкий ambient сохраняет глубину между деревьями, верхушки ловят сине-бирюзовый sky light.
    vec3 amb = mix(vec3(0.004, 0.014, 0.021), vec3(0.018, 0.046, 0.064), hemi) * openSky * ao;
    amb *= mix(0.42, 1.0, shadowFac);

    float sunWrap = foliage ? clamp((dot(n, SUNSET_DIR) + 0.42) / 1.42, 0.0, 1.0) : max(dot(n, SUNSET_DIR), 0.0);
    float skyWrap = foliage ? clamp((dot(n, SUN_DIR) + 0.35) / 1.35, 0.0, 1.0) : max(dot(n, SUN_DIR), 0.0);
    vec3 light = amb
        + vec3(0.035, 0.105, 0.135) * (sunWrap * (0.08 + 0.08 * vHeightFrac) * openSky * shadowFac)
        + vec3(0.34, 0.66, 0.86) * (skyWrap * 0.16 * openSky * shadowFac);

    // Дорожные фонари (до 4 ближайших и только до 95м — экономит цикл на сотнях дальних билбордов!)
    if (camDist < 95.0) {
        int maxLamps = min(uLampCount, 4);
        for (int i = 0; i < 4; i++) {
            if (i >= maxLamps) break;
            vec3 toL = uLamps[i] - vWorld;
            float d2 = dot(toL, toL);
            if (d2 >= 2304.0) continue;
            float dist = sqrt(max(d2, 0.01));
            float fade = smoothstep(48.0, 8.0, dist);
            vec3 lDir = toL / dist;
            float att = fade / (1.0 + d2 * 0.015);
            float ndl = foliage ? (0.35 + 0.65 * abs(dot(n, lDir))) : max(dot(n, lDir), 0.0);
            light += uLampCols[i] * ndl * att * 1.55;
        }
    }

    // Свет фар автомобиля только до 68м (ранний выход спасает GPU на дальнем лесе!)
    if (camDist < 68.0) {
        float hRaw = pineHeadlight(vWorld, n, uHeadL, uHeadDir, uHeadLeft, foliage)
                   + pineHeadlight(vWorld, n, uHeadR, uHeadDir, uHeadLeft, foliage);
        float hSum = hRaw / (1.0 + hRaw * 0.22);
        light += vec3(0.95, 0.98, 1.0) * (hSum * 2.35);
    }

    // Лёгкий влажный блеск хвои и мокрой коры после дождя (без пластикового пересвета)
    vec3 hSky = normalize(SUN_DIR + viewDir);
    float spec = pow(max(dot(n, hSky), 0.0), mix(18.0, 6.0, rough)) * (foliage ? 0.06 : 0.04) * openSky;
    vec3 col = albLin * light + vec3(0.32, 0.48, 0.62) * spec;

    // Точно тот же объёмный сине-серый горный туман, что и в worldFS (чистый ближний лес, мягкое растворение вдали)
    vec3 rayDir = -viewDir;
    vec2 sunAz = normalize(vec2(-0.58, 0.81));
    float sunScatter = clamp(dot(normalize(rayDir.xz + vec2(0.0001)), sunAz) * 0.5 + 0.5, 0.0, 1.0);
    vec3 mistBase = vec3(0.018, 0.052, 0.074);
    vec3 mistWarm = vec3(0.035, 0.075, 0.090) * (sunScatter * sunScatter) * smoothstep(-0.12, 0.14, rayDir.y);
    vec3 tougeFogCol = mistBase + mistWarm * 0.24;

    float relY = vWorld.y - uCam.y;
    float valleyPool = exp(-max(relY + 6.0, 0.0) * 0.052);
    float mistWisp = 0.89 + 0.22 * sin(vWorld.x * 0.022 + vWorld.z * 0.018 + uTime * 0.12);
    float fogDist = max(0.0, camDist - 18.0);
    float dens = mix(0.0034, 0.0082, valleyPool) * mistWisp;
    float f = 1.0 - exp(-fogDist * dens);
    col = mix(col, tougeFogCol, clamp(f, 0.0, 0.93));

    if (uHdr < 0.5) {
        col *= uExposure;
        col = clamp((col * (2.51 * col + 0.03)) / (col * (2.43 * col + 0.59) + 0.14), 0.0, 1.0);
        col = clamp(pow(max(col, vec3(0.0)), vec3(uContrast)), 0.0, 1.0);
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    outColor = vec4(col, 1.0);
}
"""

    private val forestShadowVS = """#version 300 es
uniform mat4 uLightVP;
layout(location = 0) in vec3 aPos;
layout(location = 2) in vec2 aUv;
layout(location = 3) in vec4 aInstPosScale;
layout(location = 4) in vec4 aInstRotTint;
out vec2 vUv;
void main() {
    float c = aInstRotTint.x;
    float s = aInstRotTint.y;
    float sc = aInstPosScale.w;
    vec3 p = vec3(
        (aPos.x * c + aPos.z * s) * sc,
        aPos.y * sc,
        (-aPos.x * s + aPos.z * c) * sc
    );
    vUv = aUv;
    gl_Position = uLightVP * vec4(aInstPosScale.xyz + p, 1.0);
}
"""

    private val forestShadowFS = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTex;
uniform float uAlphaCutoff;
void main() {
    if (uAlphaCutoff > 0.01 && texture(uTex, vUv).a < uAlphaCutoff) discard;
}
"""

    fun resetGlHandles() {
        forestProg = 0
        shadowProg = 0
        instanceVbo = 0
        variants.clear()
        ownedTexIds.clear()
        loaded = false
        loadedTexTier = -1
    }

    fun init(linkProgram: (String, String) -> Int) {
        resetGlHandles()
        forestProg = linkProgram(forestVS, forestFS)
        uVP = GLES30.glGetUniformLocation(forestProg, "uVP")
        uCam = GLES30.glGetUniformLocation(forestProg, "uCam")
        uTime = GLES30.glGetUniformLocation(forestProg, "uTime")
        uTex = GLES30.glGetUniformLocation(forestProg, "uTex")
        uNormalTex = GLES30.glGetUniformLocation(forestProg, "uNormalTex")
        uMrTex = GLES30.glGetUniformLocation(forestProg, "uMrTex")
        uHasNormal = GLES30.glGetUniformLocation(forestProg, "uHasNormal")
        uHasMr = GLES30.glGetUniformLocation(forestProg, "uHasMr")
        uAlphaCutoff = GLES30.glGetUniformLocation(forestProg, "uAlphaCutoff")
        uIsFoliage = GLES30.glGetUniformLocation(forestProg, "uIsFoliage")
        uIsBillboard = GLES30.glGetUniformLocation(forestProg, "uIsBillboard")
        uQualityTier = GLES30.glGetUniformLocation(forestProg, "uQualityTier")
        uTunnelFactor = GLES30.glGetUniformLocation(forestProg, "uTunnelFactor")
        uLampCount = GLES30.glGetUniformLocation(forestProg, "uLampCount")
        uLamps = GLES30.glGetUniformLocation(forestProg, "uLamps")
        uLampCols = GLES30.glGetUniformLocation(forestProg, "uLampCols")
        uHeadL = GLES30.glGetUniformLocation(forestProg, "uHeadL")
        uHeadR = GLES30.glGetUniformLocation(forestProg, "uHeadR")
        uHeadDir = GLES30.glGetUniformLocation(forestProg, "uHeadDir")
        uHeadLeft = GLES30.glGetUniformLocation(forestProg, "uHeadLeft")
        uLightVP = GLES30.glGetUniformLocation(forestProg, "uLightVP")
        uShadowMap = GLES30.glGetUniformLocation(forestProg, "uShadowMap")
        uShadowEnabled = GLES30.glGetUniformLocation(forestProg, "uShadowEnabled")
        uShadowTexel = GLES30.glGetUniformLocation(forestProg, "uShadowTexel")
        uShadowPcfMode = GLES30.glGetUniformLocation(forestProg, "uShadowPcfMode")
        uHdr = GLES30.glGetUniformLocation(forestProg, "uHdr")
        uExposure = GLES30.glGetUniformLocation(forestProg, "uExposure")
        uContrast = GLES30.glGetUniformLocation(forestProg, "uContrast")

        GLES30.glUseProgram(forestProg)
        GLES30.glUniform1i(uTex, 0)
        GLES30.glUniform1i(uNormalTex, 1)
        GLES30.glUniform1i(uMrTex, 2)
        GLES30.glUniform1i(uShadowMap, 3)

        shadowProg = linkProgram(forestShadowVS, forestShadowFS)
        uShLightVP = GLES30.glGetUniformLocation(shadowProg, "uLightVP")
        uShTex = GLES30.glGetUniformLocation(shadowProg, "uTex")
        uShAlphaCutoff = GLES30.glGetUniformLocation(shadowProg, "uAlphaCutoff")
        GLES30.glUseProgram(shadowProg)
        GLES30.glUniform1i(uShTex, 0)

        val vbos = IntArray(1)
        GLES30.glGenBuffers(1, vbos, 0)
        instanceVbo = vbos[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, instanceVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, MAX_BATCH_INSTANCES * FLOATS_PER_INST * 4, null, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    fun release(texManager: TextureManager? = null) {
        for (v in variants) {
            for (lod in v.lods) {
                for (sm in lod) sm.release()
            }
        }
        variants.clear()
        if (texManager != null) {
            for (tid in ownedTexIds) texManager.deleteTexture(tid)
        }
        ownedTexIds.clear()
        loaded = false
        loadedTexTier = -1
    }

    /**
     * Ленивая загрузка GLB-пака сосен (только на карте Touge) + генерация плотного многослойного леса.
     */
    fun ensureLoaded(assets: AssetManager, texManager: TextureManager, track: Track, texTier: Int) {
        if (forestProg == 0 || instanceVbo == 0) return
        if (loaded && loadedTexTier == texTier && placements.isNotEmpty()) return

        if (loaded) {
            release(texManager)
        }

        val assetPath = findPineAsset(assets) ?: return
        val model = try {
            ModelLoaderRegistry.load(assets, assetPath)
        } catch (_: Throwable) {
            return
        }

        // 1. Определяем только реально используемые текстуры сосен (пропускаем Checker_1m и Ref_plane!)
        val imgCount = model.images.size
        val imgIsLinear = BooleanArray(imgCount)
        val imgIsBillboard = BooleanArray(imgCount)
        val imgUsed = BooleanArray(imgCount)

        for (m in model.materials) {
            val lower = m.name.lowercase()
            if (lower.contains("checker") || lower.contains("ref_plane")) continue
            val isBb = lower.contains("billboard")
            fun mark(idx: Int, linear: Boolean) {
                if (idx in 0 until imgCount) {
                    imgUsed[idx] = true
                    if (linear) imgIsLinear[idx] = true
                    if (isBb) imgIsBillboard[idx] = true
                }
            }
            mark(m.baseColorImageIndex, false)
            mark(m.normalImageIndex, true)
            mark(m.metallicRoughnessImageIndex, true)
            mark(m.occlusionImageIndex, true)
        }

        // Загружаем Bark и Clusters в полном разрешении; на HIGH/ULTRA и Billboard-карты идут в полном качестве 1024px
        val glTexIds = IntArray(imgCount)
        val bbSample = if (texTier >= 2) 1 else 2
        val coreSample = if (texTier == 0) 2 else 1
        for (i in 0 until imgCount) {
            if (!imgUsed[i]) continue
            val img = model.images[i]
            if (img.bytes.isEmpty()) continue
            val sample = if (imgIsBillboard[i]) bbSample else coreSample
            val repeat = !imgIsBillboard[i]
            val tid = texManager.uploadEncodedImageOrZero(
                bytes = img.bytes,
                linearData = imgIsLinear[i],
                sampleSize = sample,
                repeatWrap = repeat
            )
            glTexIds[i] = tid
            if (tid != 0 && tid != texManager.whiteTexId && tid != texManager.blackTexId) {
                ownedTexIds.add(tid)
            }
        }

        // 2. Разбираем все 15 вариантов сосен и их 4 уровня LOD (LOD0, LOD1, LOD2, Billboard_LOD3)
        // Иерархия в GLB: RootNode -> Pine_<size>_<idx> -> Pine_<size>_<idx>_LOD0/1/2/Billboard_LOD3 -> mesh nodes
        val variantMap = LinkedHashMap<String, Array<ArrayList<PineSubMesh>>>(16)
        val variantHeight = HashMap<String, Float>(16)
        val variantRadius = HashMap<String, Float>(16)

        for (nd in model.nodes) {
            if (nd.primitives.isEmpty()) continue
            val name = nd.name
            val lower = name.lowercase()
            if (!lower.startsWith("pine_")) continue

            val lodIdx = when {
                lower.contains("_lod0_") -> 0
                lower.contains("_lod1_") -> 1
                lower.contains("_lod2_") -> 2
                lower.contains("_lod3_") || lower.contains("billboard") -> 3
                else -> continue
            }

            // Имя варианта, например "Pine_big_1", "Pine_large_2", "Pine_sapling_3"
            val parts = name.split("_")
            if (parts.size < 3) continue
            val variantKey = "${parts[0]}_${parts[1]}_${parts[2]}"

            // Пивот каждого LOD-уровня лежит в его родительском узле (сдвиги Z = 0 / -20 / -40 / -60, X = 0..151м)
            val lodParentIdx = nd.parentIndex
            val lodWorldM = if (lodParentIdx in model.nodes.indices) {
                model.computeWorldMatrix(lodParentIdx)
            } else {
                model.computeWorldMatrix(nd.index)
            }
            val meshWorldM = model.computeWorldMatrix(nd.index)
            // Вычитаем мировую позицию пивота LOD -> каждый LOD0/1/2/3 стоит ровно в (0,0,0), +Y вверх!
            val localCenteredM = meshWorldM.copyOf()
            localCenteredM[12] -= lodWorldM[12]
            localCenteredM[13] -= lodWorldM[13]
            localCenteredM[14] -= lodWorldM[14]

            val lodArr = variantMap.getOrPut(variantKey) { Array(4) { ArrayList(2) } }

            for (prim in nd.primitives) {
                val baked = MeshGeometryUtils.bakeMatrix4(prim, localCenteredM)
                val matDef = model.materials.getOrNull(baked.materialIndex)
                val matLower = matDef?.name?.lowercase() ?: ""
                val isBb = (lodIdx == 3) || matLower.contains("billboard")
                val isFol = isBb || matLower.contains("cluster")

                val albId = resolveTex(matDef?.baseColorImageIndex ?: -1, glTexIds, texManager.whiteTexId)
                val nrmId = resolveTex(matDef?.normalImageIndex ?: -1, glTexIds, 0)
                val mrId = resolveTex(matDef?.metallicRoughnessImageIndex ?: -1, glTexIds, 0)

                val sub = createInstancedSubMesh(
                    vertices = baked.vertices,
                    indices = baked.indices,
                    albedoTexId = albId,
                    normalTexId = nrmId,
                    mrTexId = mrId,
                    isFoliage = isFol,
                    isBillboard = isBb,
                    doubleSided = isFol,
                    alphaCutoff = when {
                        isBb -> 0.38f
                        isFol -> 0.32f
                        else -> 0f
                    }
                )
                if (sub != null) {
                    lodArr[lodIdx].add(sub)
                }

                // Измеряем реальную высоту и радиус кроны по LOD0
                if (lodIdx == 0) {
                    val prevH = variantHeight[variantKey] ?: 0f
                    variantHeight[variantKey] = max(prevH, baked.aabb.maxY)
                    val r = max(
                        max(abs(baked.aabb.minX), abs(baked.aabb.maxX)),
                        max(abs(baked.aabb.minZ), abs(baked.aabb.maxZ))
                    )
                    val prevR = variantRadius[variantKey] ?: 0f
                    variantRadius[variantKey] = max(prevR, r)
                }
            }
        }

        variants.clear()
        for ((vName, lodArr) in variantMap) {
            // Все 4 LOD должны быть непустыми (если какой-то LOD отсутствует, подставляем ближайший)
            val fallback = lodArr.firstOrNull { it.isNotEmpty() } ?: continue
            val finalLods = Array<List<PineSubMesh>>(4) { idx ->
                if (lodArr[idx].isNotEmpty()) lodArr[idx] else fallback
            }
            val lower = vName.lowercase()
            val szClass = when {
                lower.contains("large") -> CLASS_LARGE
                lower.contains("big") -> CLASS_BIG
                lower.contains("medium") -> CLASS_MEDIUM
                lower.contains("small") -> CLASS_SMALL
                else -> CLASS_SAPLING
            }
            variants.add(
                PineVariant(
                    name = vName,
                    sizeClass = szClass,
                    heightM = (variantHeight[vName] ?: 12f).coerceAtLeast(1.2f),
                    radiusM = (variantRadius[vName] ?: 3.5f).coerceAtLeast(0.7f),
                    lods = finalLods
                )
            )
        }

        if (variants.isEmpty()) return

        val totalBuckets = variants.size * 4
        bucketData = Array(totalBuckets) { FloatArray(MAX_BATCH_INSTANCES * FLOATS_PER_INST) }
        bucketCounts = IntArray(totalBuckets)
        shadowBucketData = Array(variants.size) { FloatArray(MAX_BATCH_INSTANCES * FLOATS_PER_INST) }
        shadowBucketCounts = IntArray(variants.size)

        val tHash = track.mapId.index * 31 + track.n
        if (placements.isEmpty() || placementsTrackHash != tHash) {
            generateForestPlacements(track)
            placementsTrackHash = tHash
        }

        loadedTexTier = texTier
        loaded = true
    }

    private fun findPineAsset(assets: AssetManager): String? {
        val candidates = arrayOf(PINE_GLB_ASSET, "models/$PINE_GLB_ASSET")
        for (p in candidates) {
            try {
                assets.open(p).close()
                return p
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun resolveTex(imgIdx: Int, glTexIds: IntArray, fallback: Int): Int {
        if (imgIdx in glTexIds.indices && glTexIds[imgIdx] != 0) return glTexIds[imgIdx]
        return fallback
    }

    private fun createInstancedSubMesh(
        vertices: FloatArray,
        indices: IntArray,
        albedoTexId: Int,
        normalTexId: Int,
        mrTexId: Int,
        isFoliage: Boolean,
        isBillboard: Boolean,
        doubleSided: Boolean,
        alphaCutoff: Float
    ): PineSubMesh? {
        if (vertices.isEmpty() || indices.isEmpty() || instanceVbo == 0) return null

        val vaos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        val vao = vaos[0]
        if (vao == 0) return null

        val bufs = IntArray(2)
        GLES30.glGenBuffers(2, bufs, 0)
        val vbo = bufs[0]
        val ibo = bufs[1]
        if (vbo == 0 || ibo == 0) {
            GLES30.glDeleteVertexArrays(1, vaos, 0)
            return null
        }

        GLES30.glBindVertexArray(vao)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val vBuf = ByteBuffer.allocateDirect(vertices.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        vBuf.put(vertices).position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, vBuf, GLES30.GL_STATIC_DRAW)

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
        val iBuf = ByteBuffer.allocateDirect(indices.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
        iBuf.put(indices).position(0)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * 4, iBuf, GLES30.GL_STATIC_DRAW)

        // Атрибуты вершины дерева (32 байта: pos3 + nrm3 + uv2)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 32, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 32, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, 32, 24)

        // Инстанс-атрибуты из общего instanceVbo (32 байта: posScale4 + rotTint4, divisor = 1)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, instanceVbo)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 4, GLES30.GL_FLOAT, false, 32, 0)
        GLES30.glVertexAttribDivisor(3, 1)
        GLES30.glEnableVertexAttribArray(4)
        GLES30.glVertexAttribPointer(4, 4, GLES30.GL_FLOAT, false, 32, 16)
        GLES30.glVertexAttribDivisor(4, 1)

        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        return PineSubMesh(
            vao = vao,
            vbo = vbo,
            ibo = ibo,
            indexCount = indices.size,
            albedoTexId = albedoTexId,
            normalTexId = normalTexId,
            mrTexId = mrTexId,
            isFoliage = isFoliage,
            isBillboard = isBillboard,
            doubleSided = doubleSided,
            alphaCutoff = alphaCutoff
        )
    }

    /**
     * Размещает густой 5-слойный японский хвойный лес (~6000–7000 сосен и подлеска из GLB) вдоль всей трассы Touge:
     * - Задействованы все 15 вариантов сосен (sapling, small, medium, big, large) со случайными масштабами и поворотами
     * - Плотный придорожный ярус из молодых сосен и кустарников закрывает пустые просветы под стволами высоких сосен
     * - Пространственный индекс проверяет дистанцию до ВСЕХ 960 сегментов трассы (0 пересечений с дорогой и отбойниками!)
     * - Точная посадка через TougeBuilder.sampleTerrainYAtWorld() с заглублением корня под крутизну склона
     */
    private fun generateForestPlacements(t: Track) {
        placements.clear()
        val byClass = Array(5) { ArrayList<Int>(4) }
        for (idx in variants.indices) {
            byClass[variants[idx].sizeClass].add(idx)
        }
        fun pickVariant(szClass: Int, rnd: Random): Int {
            val list = byClass[szClass]
            if (list.isNotEmpty()) return list[rnd.nextInt(list.size)]
            return rnd.nextInt(variants.size)
        }

        val roadGrid = TougeBuilder.RoadSpatialGrid(t)
        val hf = TougeBuilder.activeHeightfield ?: return

        // Пространственный хэш (ячейка 5м x 5м) против наложения стволов друг на друга
        val cellSize = 5.0f
        val grid = HashMap<Long, ArrayList<Int>>(8192)
        fun cellKey(cx: Int, cz: Int): Long = (cx.toLong() shl 32) xor (cz.toLong() and 0xFFFFFFFFL)

        fun hasTreeTooClose(wx: Float, wz: Float, minSpacing: Float): Boolean {
            val minD2 = minSpacing * minSpacing
            val gx = kotlin.math.floor(wx / cellSize).toInt()
            val gz = kotlin.math.floor(wz / cellSize).toInt()
            for (ox in -1..1) {
                for (oz in -1..1) {
                    val bucket = grid[cellKey(gx + ox, gz + oz)] ?: continue
                    for (idx in 0 until bucket.size) {
                        val tr = placements[bucket[idx]]
                        val dx = wx - tr.x
                        val dz = wz - tr.z
                        if (dx * dx + dz * dz < minD2) return true
                    }
                }
            }
            return false
        }

        fun registerTree(tr: TreePlacement) {
            val id = placements.size
            placements.add(tr)
            val gx = kotlin.math.floor(tr.x / cellSize).toInt()
            val gz = kotlin.math.floor(tr.z / cellSize).toInt()
            grid.getOrPut(cellKey(gx, gz)) { ArrayList(4) }.add(id)
        }

        val rnd = Random(420779)

        fun tryPlaceOnSide(
            segIdx: Int,
            side: Float,
            latMin: Float,
            latMax: Float,
            alongSpread: Float,
            szClass: Int,
            scaleMin: Float,
            scaleMax: Float,
            minSpacing: Float,
            roadClearance: Float
        ) {
            val i = ((segIdx % t.n) + t.n) % t.n
            if (t.isBridge[i] || t.isTunnel[i]) return
            val lat = latMin + rnd.nextFloat() * (latMax - latMin)
            val alongJitter = (rnd.nextFloat() - 0.5f) * alongSpread
            val li = t.lx(i); val lzi = t.lz(i)
            val wx = t.cx[i] + li * side * (t.halfWidth[i] + lat) + t.tx[i] * alongJitter
            val wz = t.cz[i] + lzi * side * (t.halfWidth[i] + lat) + t.tz[i] * alongJitter

            if (!roadGrid.isClearOfAllRoadSegments(wx, wz, roadClearance)) return
            if (hasTreeTooClose(wx, wz, minSpacing)) return

            val vIdx = pickVariant(szClass, rnd)
            val v = variants[vIdx]
            val sc = scaleMin + rnd.nextFloat() * (scaleMax - scaleMin)
            val groundY = hf.sampleBilinear(wx, wz)
            val slope = hf.sampleSlope(wx, wz)
            val sink = when (szClass) {
                CLASS_SAPLING -> 0.10f + slope * 0.22f
                CLASS_SMALL -> 0.20f + slope * 0.35f
                else -> 0.35f + slope * 0.65f
            }
            val wy = groundY - sink

            val yaw = rnd.nextFloat() * (2f * PI.toFloat())
            val tint = 0.76f + rnd.nextFloat() * 0.38f
            val scaledH = v.heightM * sc
            val scaledR = v.radiusM * sc
            val sphereR = sqrt((scaledH * 0.55f) * (scaledH * 0.55f) + scaledR * scaledR)

            registerTree(
                TreePlacement(
                    variantIdx = vIdx,
                    sizeClass = szClass,
                    x = wx,
                    y = wy,
                    z = wz,
                    scale = sc,
                    cosYaw = cos(yaw),
                    sinYaw = sin(yaw),
                    tint = tint,
                    cullCenterY = wy + scaledH * 0.48f,
                    cullRadius = sphereR
                )
            )
        }

        // Высаживаем 5 плотных органичных ярусов хвойного леса по обеим сторонам перевала!
        for (i in 0 until t.n) {
            if (t.isBridge[i] || t.isTunnel[i]) continue
            for (side in floatArrayOf(-1f, 1f)) {
                // Ярус 0: Густой придорожный подлесок, молодые сосны и хвойные кусты (2 попытки — закрывает голый грунт и просветы под стволами!)
                for (a in 0 until 2) {
                    if (rnd.nextFloat() < 0.82f) {
                        val isSmall = rnd.nextFloat() < 0.48f
                        tryPlaceOnSide(
                            segIdx = i, side = side,
                            latMin = 2.0f, latMax = 8.2f, alongSpread = 2.8f,
                            szClass = if (isSmall) CLASS_SMALL else CLASS_SAPLING,
                            scaleMin = if (isSmall) 0.75f else 0.95f,
                            scaleMax = if (isSmall) 1.38f else 1.85f,
                            minSpacing = if (isSmall) 2.1f else 1.65f,
                            roadClearance = 2.05f
                        )
                    }
                }

                // Ярус 1: Плотная ближняя стена хвойного леса на склоне (3 попытки: small + medium + big сосны)
                for (a in 0 until 3) {
                    if (rnd.nextFloat() < 0.86f) {
                        val r = rnd.nextFloat()
                        val szClass = when {
                            r < 0.24f -> CLASS_SMALL
                            r < 0.64f -> CLASS_MEDIUM
                            else -> CLASS_BIG
                        }
                        tryPlaceOnSide(
                            segIdx = i, side = side,
                            latMin = 4.4f, latMax = 18.5f, alongSpread = 3.0f,
                            szClass = szClass,
                            scaleMin = if (szClass == CLASS_SMALL) 0.95f else 0.82f,
                            scaleMax = if (szClass == CLASS_SMALL) 1.45f else 1.24f,
                            minSpacing = if (szClass == CLASS_SMALL) 2.5f else 3.2f,
                            roadClearance = if (szClass == CLASS_SMALL) 3.0f else 4.2f
                        )
                    }
                }

                // Ярус 2: Густой средне-горный лес по склонам (оптимизирован против лишнего overdraw в глубине)
                if (rnd.nextFloat() < 0.86f) {
                    val r = rnd.nextFloat()
                    val szClass = when {
                        r < 0.25f -> CLASS_MEDIUM
                        r < 0.65f -> CLASS_BIG
                        else -> CLASS_LARGE
                    }
                    tryPlaceOnSide(
                        segIdx = i, side = side,
                        latMin = 16.5f, latMax = 42.0f, alongSpread = 3.8f,
                        szClass = szClass,
                        scaleMin = if (szClass == CLASS_LARGE) 0.82f else 0.90f,
                        scaleMax = if (szClass == CLASS_LARGE) 1.20f else 1.32f,
                        minSpacing = 5.6f,
                        roadClearance = 6.2f
                    )
                }

                // Ярус 3: Глубокий склон и лесистая долина (крупные сосны в тумане до 82 м)
                if (i % 2 == 0 && rnd.nextFloat() < 0.82f) {
                    val isLarge = rnd.nextFloat() < 0.62f
                    tryPlaceOnSide(
                        segIdx = i, side = side,
                        latMin = 38.0f, latMax = 82.0f, alongSpread = 5.0f,
                        szClass = if (isLarge) CLASS_LARGE else CLASS_BIG,
                        scaleMin = 0.90f, scaleMax = 1.32f,
                        minSpacing = 8.4f,
                        roadClearance = 8.0f
                    )
                }

                // Ярус 4: Дальняя линия леса на склонах гор (лёгкие Billboard_LOD3, 78..126 м)
                if (i % 3 == 0 && rnd.nextFloat() < 0.72f) {
                    tryPlaceOnSide(
                        segIdx = i, side = side,
                        latMin = 78.0f, latMax = 126.0f, alongSpread = 6.5f,
                        szClass = if (rnd.nextFloat() < 0.75f) CLASS_LARGE else CLASS_BIG,
                        scaleMin = 1.00f, scaleMax = 1.40f,
                        minSpacing = 11.5f,
                        roadClearance = 10.0f
                    )
                }
            }
        }
        totalTreeCount = placements.size
    }

    /**
     * За один проход без аллокаций распределяет все видимые деревья строго по ОДНОМУ уровню LOD (0 / 1 / 2 / 3)
     * с frustum culling и адаптивной дальностью прорисовки под профиль качества.
     */
    fun prepareVisible(camX: Float, camY: Float, camZ: Float, frustum: FrustumCuller, quality: QualityLevel) {
        if (!loaded || variants.isEmpty()) return
        for (k in 0 until bucketCounts.size) bucketCounts[k] = 0

        val d0: Float
        val d1: Float
        val d2: Float
        val dMax: Float
        // Сбалансированные дистанции LOD для стабильных 60 FPS без перегрева GPU на Android!
        when (quality) {
            QualityLevel.LOW -> { d0 = 15f; d1 = 30f; d2 = 54f; dMax = 185f }
            QualityLevel.MEDIUM -> { d0 = 19f; d1 = 38f; d2 = 68f; dMax = 235f }
            QualityLevel.HIGH -> { d0 = 24f; d1 = 48f; d2 = 84f; dMax = 290f }
            QualityLevel.ULTRA -> { d0 = 30f; d1 = 60f; d2 = 104f; dMax = 345f }
        }
        val d0Sq = d0 * d0
        val d1Sq = d1 * d1
        val d2Sq = d2 * d2
        val dMaxSq = dMax * dMax
        val sapMaxSq = 76f * 76f
        val smallMaxSq = 150f * 150f

        var visCount = 0
        for (i in 0 until placements.size) {
            val tr = placements[i]
            val dx = tr.x - camX
            val dy = tr.cullCenterY - camY
            val dz = tr.z - camZ
            val distSq = dx * dx + dy * dy + dz * dz
            val limitSq = when (tr.sizeClass) {
                CLASS_SAPLING -> min(dMaxSq, sapMaxSq)
                CLASS_SMALL -> min(dMaxSq, smallMaxSq)
                else -> dMaxSq
            }
            if (distSq > limitSq) continue
            if (!frustum.isSphereVisible(tr.x, tr.cullCenterY, tr.z, tr.cullRadius)) continue

            // Строго один уровень LOD; гигантские Pine_large (>16м от дороги) стартуют с LOD1 (вдвое меньше полигонов!)
            val lod = when {
                tr.sizeClass == CLASS_SAPLING -> when {
                    distSq < d0Sq * 0.40f -> 0
                    distSq < d1Sq * 0.45f -> 1
                    distSq < d2Sq * 0.50f -> 2
                    else -> 3
                }
                tr.sizeClass == CLASS_LARGE -> when {
                    distSq < d1Sq -> 1
                    distSq < d2Sq -> 2
                    else -> 3
                }
                distSq < d0Sq -> 0
                distSq < d1Sq -> 1
                distSq < d2Sq -> 2
                else -> 3
            }

            val bIdx = tr.variantIdx * 4 + lod
            val cnt = bucketCounts[bIdx]
            if (cnt >= MAX_BATCH_INSTANCES) continue
            val arr = bucketData[bIdx]
            val o = cnt * FLOATS_PER_INST
            arr[o] = tr.x
            arr[o + 1] = tr.y
            arr[o + 2] = tr.z
            arr[o + 3] = tr.scale
            arr[o + 4] = tr.cosYaw
            arr[o + 5] = tr.sinYaw
            arr[o + 6] = tr.tint
            arr[o + 7] = 0f
            bucketCounts[bIdx] = cnt + 1
            visCount++
        }
        lastVisibleTrees = visCount
    }

    /**
     * Инстансированный проход теней ближнего леса в Depth FBO (реальные тени крон сосен на мокром асфальте!).
     */
    fun drawShadows(lightVP: FloatArray, centerX: Float, centerZ: Float, extent: Float) {
        if (!loaded || shadowProg == 0 || variants.isEmpty()) return
        for (k in 0 until shadowBucketCounts.size) shadowBucketCounts[k] = 0

        // Ограничиваем проход теней леса только ближайшими к дороге деревьями (макс. 28 деревьев) — экономит ~100k alpha-test треугольников!
        val rMax = extent + 2f
        val rMaxSq = rMax * rMax
        var any = false
        var totalCast = 0

        for (i in 0 until placements.size) {
            if (totalCast >= 28) break
            val tr = placements[i]
            if (tr.sizeClass == CLASS_SAPLING || tr.sizeClass == CLASS_SMALL) continue
            val dx = tr.x - centerX
            val dz = tr.z - centerZ
            if (dx * dx + dz * dz > rMaxSq) continue
            val vIdx = tr.variantIdx
            val cnt = shadowBucketCounts[vIdx]
            if (cnt >= MAX_BATCH_INSTANCES) continue
            totalCast++
            val arr = shadowBucketData[vIdx]
            val o = cnt * FLOATS_PER_INST
            arr[o] = tr.x
            arr[o + 1] = tr.y
            arr[o + 2] = tr.z
            arr[o + 3] = tr.scale
            arr[o + 4] = tr.cosYaw
            arr[o + 5] = tr.sinYaw
            arr[o + 6] = tr.tint
            arr[o + 7] = 0f
            shadowBucketCounts[vIdx] = cnt + 1
            any = true
        }
        if (!any) return

        GLES30.glUseProgram(shadowProg)
        GLES30.glUniformMatrix4fv(uShLightVP, 1, false, lightVP, 0)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)

        for (vIdx in 0 until variants.size) {
            val cnt = shadowBucketCounts[vIdx]
            if (cnt <= 0) continue
            uploadInstanceBatch(shadowBucketData[vIdx], cnt)
            // Для теней используем LOD2 (полный 3D-силуэт кроны при минимуме треугольников!)
            val meshes = variants[vIdx].lods[2]
            for (m in meshes) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, m.albedoTexId)
                GLES30.glUniform1f(uShAlphaCutoff, if (m.alphaCutoff > 0.01f) 0.45f else 0f)
                GLES30.glBindVertexArray(m.vao)
                GLES30.glDrawElementsInstanced(GLES30.GL_TRIANGLES, m.indexCount, GLES30.GL_UNSIGNED_INT, 0, cnt)
            }
        }
        GLES30.glBindVertexArray(0)
    }

    /**
     * Основной инстансированный проход отрисовки всех видимых сосен (LOD0..LOD3).
     */
    fun draw(
        vp: FloatArray,
        camX: Float, camY: Float, camZ: Float,
        elapsed: Float,
        quality: QualityLevel,
        tunnelFac: Float,
        lampPosBuf: FloatArray,
        lampColBuf: FloatArray,
        headLX: Float, headLY: Float, headLZ: Float,
        headRX: Float, headRY: Float, headRZ: Float,
        headDirX: Float, headDirY: Float, headDirZ: Float,
        headLeftX: Float, headLeftZ: Float,
        shadowMapper: ShadowMapper,
        sceneHdr: Boolean
    ) {
        if (!loaded || forestProg == 0 || variants.isEmpty() || lastVisibleTrees <= 0) return

        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)

        GLES30.glUseProgram(forestProg)
        GLES30.glUniformMatrix4fv(uVP, 1, false, vp, 0)
        GLES30.glUniform3f(uCam, camX, camY, camZ)
        GLES30.glUniform1f(uTime, elapsed)
        GLES30.glUniform1i(uQualityTier, quality.tierIndex)
        GLES30.glUniform1f(uTunnelFactor, tunnelFac)
        GLES30.glUniform1i(uLampCount, quality.activeLamps)
        GLES30.glUniform3fv(uLamps, 8, lampPosBuf, 0)
        GLES30.glUniform3fv(uLampCols, 8, lampColBuf, 0)
        GLES30.glUniform3f(uHeadL, headLX, headLY, headLZ)
        GLES30.glUniform3f(uHeadR, headRX, headRY, headRZ)
        GLES30.glUniform3f(uHeadDir, headDirX, headDirY, headDirZ)
        GLES30.glUniform3f(uHeadLeft, headLeftX, 0f, headLeftZ)
        GLES30.glUniformMatrix4fv(uLightVP, 1, false, shadowMapper.lightVP, 0)
        GLES30.glUniform1f(uShadowEnabled, if (shadowMapper.ready) 1f else 0f)
        GLES30.glUniform1f(uShadowTexel, if (shadowMapper.mapSize > 0) 1f / shadowMapper.mapSize else 0f)
        GLES30.glUniform1i(uShadowPcfMode, quality.shadowPcfMode)
        val shTex = shadowMapper.bindTexId
        if (shTex != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shTex)
        }
        GLES30.glUniform1f(uHdr, if (sceneHdr) 1f else 0f)
        GLES30.glUniform1f(uExposure, quality.exposure)
        GLES30.glUniform1f(uContrast, quality.contrast)

        var lastTex0 = -1
        var lastTex1 = -1
        var lastTex2 = -1
        var lastDoubleSided: Boolean? = null

        for (vIdx in 0 until variants.size) {
            val v = variants[vIdx]
            for (lod in 0..3) {
                val bIdx = vIdx * 4 + lod
                val cnt = bucketCounts[bIdx]
                if (cnt <= 0) continue

                uploadInstanceBatch(bucketData[bIdx], cnt)
                val subMeshes = v.lods[lod]
                for (m in subMeshes) {
                    if (lastDoubleSided != m.doubleSided) {
                        if (m.doubleSided) GLES30.glDisable(GLES30.GL_CULL_FACE)
                        else {
                            GLES30.glEnable(GLES30.GL_CULL_FACE)
                            GLES30.glCullFace(GLES30.GL_BACK)
                        }
                        lastDoubleSided = m.doubleSided
                    }

                    if (m.albedoTexId != lastTex0) {
                        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, m.albedoTexId)
                        lastTex0 = m.albedoTexId
                    }
                    val hasNrm = m.normalTexId != 0
                    if (hasNrm && m.normalTexId != lastTex1) {
                        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, m.normalTexId)
                        lastTex1 = m.normalTexId
                    }
                    val hasMr = m.mrTexId != 0
                    if (hasMr && m.mrTexId != lastTex2) {
                        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, m.mrTexId)
                        lastTex2 = m.mrTexId
                    }

                    GLES30.glUniform1f(uHasNormal, if (hasNrm) 1f else 0f)
                    GLES30.glUniform1f(uHasMr, if (hasMr) 1f else 0f)
                    GLES30.glUniform1f(uAlphaCutoff, m.alphaCutoff)
                    GLES30.glUniform1f(uIsFoliage, if (m.isFoliage) 1f else 0f)
                    GLES30.glUniform1f(uIsBillboard, if (m.isBillboard) 1f else 0f)

                    GLES30.glBindVertexArray(m.vao)
                    GLES30.glDrawElementsInstanced(GLES30.GL_TRIANGLES, m.indexCount, GLES30.GL_UNSIGNED_INT, 0, cnt)
                }
            }
        }

        GLES30.glBindVertexArray(0)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    private fun uploadInstanceBatch(data: FloatArray, count: Int) {
        val floats = count * FLOATS_PER_INST
        System.arraycopy(data, 0, instUploadArray, 0, floats)
        instUploadBuf.position(0)
        instUploadBuf.put(instUploadArray, 0, floats)
        instUploadBuf.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, instanceVbo)
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, floats * 4, instUploadBuf)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }
}

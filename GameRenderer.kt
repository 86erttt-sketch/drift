package com.example.shutoku

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Build
import android.os.PowerManager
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

enum class GameMode {
    GARAGE,
    DRIVING
}

class GameRenderer(private val context: Context) : GLSurfaceView.Renderer {
    private val track = Track()
    private val car = Car(track)
    private val localRoadHeight: (Float, Float) -> Float = { x, z ->
        track.surfaceHeightNear(x, z, car.nearestIdx)
    }
    private var remoteRoadIndex = 0
    private val remoteRoadHeight: (Float, Float) -> Float = { x, z ->
        track.surfaceHeightNear(x, z, remoteRoadIndex)
    }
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
    private val tougeForest = TougeForestRenderer()
    val lan = LocalMultiplayer(context)
    val carCustomization = CarCustomizationStore(context)
    @Volatile private var tuningDirty: Boolean = true
    @Volatile private var techTuningDirty: Boolean = true
    private val localTech = CarTechConfig()
    private val tmpPaintCfg = CarPaintConfig()
    private val tmpPaintLin = FloatArray(3)

    // Пул 3D-сборок по типу авто (макс. 3 модели в VRAM: если игроки на одинаковых авто — память не дублируется!)
    private val assemblyPool = arrayOfNulls<CarAssembly>(CarId.values().size)
    private val remotePoses = Array(LocalMultiplayer.MAX_PLAYERS) { RemoteCarPose() }
    private val remoteRootMatrices = Array(LocalMultiplayer.MAX_PLAYERS) { FloatArray(16) }
    private val remoteRendered = BooleanArray(LocalMultiplayer.MAX_PLAYERS)
    private var remotePoseCount = 0
    private val localRootMatrixCopy = FloatArray(16)

    private var cityTextures: CityTextures? = null
    private var activeTexTier = -1
    private var activeShadowSize = -1
    private var cityWorld: CityWorld? = null
    private var carAssembly: CarAssembly? = null
    private var loadError: String? = null
    @Volatile var gameMode: GameMode = GameMode.GARAGE
        private set
    @Volatile var selectedCar: CarSpec = CarCatalog.SKYLINE_R34
        private set
    @Volatile var selectedMap: MapId = MapId.SHUTOKU_CITY
        private set
    @Volatile private var pendingCarId: CarId? = null
    @Volatile private var pendingMapId: MapId? = null
    @Volatile private var pendingEnterGarage: Boolean = false
    @Volatile private var pendingStartDrive: Boolean = false
    @Volatile var hudEditPaused: Boolean = false
    private var skyVao = 0
    private var skyVbo = 0

    // Шейдер мира (GGX асфальт с нормал-мапой и анти-тайлингом, 6 фасадов, читаемые указатели)
    private var worldProg = 0
    private var wVP = 0
    private var wCam = 0
    private var wTime = 0
    private var wMatType = 0
    private var wAlbedo = 0
    private var wAux = 0
    private var wNormalDetail = 0
    private var wRoadNormal = 0
    private var wRoadRough = 0
    private var wRoadWear = 0
    private var wSoil = 0
    private var wPassEnv = 0
    private var wRoadPortals = 0
    private var wUseRoadPbr = 0
    private var wWetEnabled = 0
    private var wMicroDetail = 0
    private var wQualityTier = 0
    private var wHdr = 0
    private var wExposure = 0
    private var wContrast = 0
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
    private var wHeadLeft = 0
    private var wTailPos = 0
    private var wTailHalf = 0
    private val beamL = FloatArray(3)
    private val beamR = FloatArray(3)
    private val beamForward = FloatArray(3)
    private val beamLeft = FloatArray(3)
    private val tailCenter = FloatArray(3)
    private var tailHalf = 0f
    private var wBrake = 0
    private var wReverse = 0
    private var wFlamePos = 0
    private var wFlameInt = 0
    private var wLightVP = 0
    private var wShadowMap = 0
    private var wShadowEnabled = 0
    private var wShadowTexel = 0
    private var wShadowPcfMode = 0
    private var wIsTouge = 0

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
    private var mClearcoatRoughness = 0
    private var mEmissive = 0
    private var mEmissiveBoost = 0
    private var mUnlitNightMix = 0
    private var mMetalRoughTex = 0
    private var mHasMetalRoughTex = 0
    private var mNormalTex = 0
    private var mHasNormalTex = 0
    private var mNormalScale = 0
    private var mOcclusionTex = 0
    private var mHasOcclusionTex = 0
    private var mOcclusionStrength = 0
    private var mEmissiveTex = 0
    private var mHasEmissiveTex = 0
    private var mClearcoatRoughTex = 0
    private var mHasClearcoatRoughTex = 0
    private var mClearcoatUvScale = 0
    private var mDetailUvScale = 0
    private var mIsCarPaint = 0
    private var mMatClass = 0
    private var mFpvGlass = 0
    private var mIsTouge = 0
    private var mEnvCube = 0
    private var mEnvMaxMip = 0
    private var mEnvRot = 0
    private var mCarGroundY = 0
    private var mFlamePos = 0
    private var mFlameInt = 0
    private var mHeadL = 0
    private var mHeadR = 0
    private var mHeadDir = 0
    private var mHeadLeft = 0
    private var mSubject = 0
    private var mBodyToWorld = 0
    private var mFrontArch = 0
    private var mRearArch = 0
    private var mTailPos = 0
    private var mBrake = 0
    private var mLightVP = 0
    private var mShadowMap = 0
    private var mShadowEnabled = 0
    private var mShadowTexel = 0
    private var mShadowPcfMode = 0
    private var mHdr = 0
    private val frameExposure = FloatArray(3)
    private var mTime = 0
    private var skyTier = 0
    private var mExposure = 0
    private var mContrast = 0

    // Шейдер ночного неба Токио
    private var skyProg = 0
    private var uSkyFwd = 0
    private var uSkyRight = 0
    private var uSkyUp = 0
    private var uSkyTanFov = 0
    private var uSkyAspect = 0
    private var uSkyTime = 0
    private var uSkyHdr = 0
    private var uSkyExposure = 0
    private var uSkyContrast = 0
    private var uSkyIsTouge = 0

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val lampPosBuf = FloatArray(24)
    private val lampColBuf = FloatArray(24)
    private val neonPosBuf = FloatArray(18)
    private val neonColBuf = FloatArray(18)
    private val lampSet = LightSet(8, lampPosBuf, lampColBuf)
    private val neonSet = LightSet(6, neonPosBuf, neonColBuf)
    private val pickIdx = IntArray(8)
    private val pickDist = FloatArray(8)
    private var transOrder = IntArray(32)
    private var transDepthSq = FloatArray(32)

    private var surfaceW = 1
    private var surfaceH = 1
    private var aspect = 1.8f
    private var last = 0L
    private var startNs = 0L
    private var physicsAccumulator = 0f
    private var glReady = false
    private var frameCounter = 0
    private var pendingLandmarkLoad = false

    // Кэш ближайших источников света (убирает перебор сотен фонарей/вывесок каждый кадр)
    private var tunnelLight = Float.NaN
    private var lastLightX = Float.NaN
    private var lastLightZ = Float.NaN
    private var lastLightYaw = 0f
    private var lastLightDriving = false
    private var lastLightLamps = -1
    private var lastLightNeons = -1
    private var lightsCacheDirty = true

    // Кэш карты теней (не перерисовываем 2048x2048 Depth FBO в гараже и при стоянке)
    private var lastShadowX = Float.NaN
    private var lastShadowZ = Float.NaN
    private var lastShadowYaw = 0f
    private var lastShadowY = 0f
    private var lastShadowPitch = 0f
    private var lastShadowRoll = 0f
    private var lastShadowSteer = 0f
    private var lastShadowExt = -1f
    private var lastShadowMapSize = -1
    private var lastShadowCarId: CarId? = null
    private var lastShadowMapId: MapId? = null
    private var lastShadowInGarage = false
    private var shadowCacheDirty = true

    // Кэш текста HUD (обновляем ~10 раз/сек вместо 60 аллокаций String.format/сек на GL-потоке)
    private var lastHudBuildSec = -1f

    // Жёсткий стабильный лок на 60 FPS (16.667 мс на кадр, без рывков и паразитных 120/144 Гц!)
    private var nextFrameDeadlineNs = 0L

    @Volatile var hud: String = "ЗАГРУЗКА SHUTOKU..."
    @Volatile var hudError: String? = null
        private set
    @Volatile var hudSpeedKmh: Int = 0
        private set
    @Volatile var hudRpmNorm: Float = 0f
        private set
    @Volatile var hudGear: Int = 1
        private set
    @Volatile var hudReversing: Boolean = false
        private set
    @Volatile var hudLap: Int = 1
        private set
    @Volatile var hudLapTimeSec: Float = 0f
        private set
    @Volatile var hudBestTimeSec: Float = 0f
        private set
    @Volatile var hudDriftDeg: Int = 0
        private set
    @Volatile var hudCarX: Float = 0f
        private set
    @Volatile var hudCarZ: Float = 0f
        private set
    @Volatile var hudCarHeading: Float = 0f
        private set
    @Volatile var hudNearestIdx: Int = 0
        private set
    @Volatile var hudTrackVersion: Int = 1
        private set

    @Volatile var hudRemoteCount: Int = 0
        private set
    private val hudRemoteX = FloatArray(LocalMultiplayer.MAX_PLAYERS)
    private val hudRemoteZ = FloatArray(LocalMultiplayer.MAX_PLAYERS)
    private val remoteCopyLock = Any()

    fun copyRemoteMarkers(outX: FloatArray, outZ: FloatArray): Int {
        synchronized(remoteCopyLock) {
            val c = min(hudRemoteCount, min(outX.size, outZ.size))
            for (i in 0 until c) {
                outX[i] = hudRemoteX[i]
                outZ[i] = hudRemoteZ[i]
            }
            return c
        }
    }

    private val trackCopyLock = Any()

    fun copyTrackPoints2D(): Pair<FloatArray, FloatArray> {
        synchronized(trackCopyLock) {
            return Pair(track.cx.copyOf(), track.cz.copyOf())
        }
    }

    fun reportExternalError(msg: String) {
        if (loadError == null) loadError = msg
        hudError = loadError ?: msg
        hud = loadError ?: msg
    }

    fun pauseSound() = sound.stop()
    fun resumeSound() = sound.start()

    fun selectNextCar(): CarSpec {
        val all = CarCatalog.ALL
        val next = all[(selectedCar.id.index + 1) % all.size]
        selectedCar = next
        pendingCarId = next.id
        return next
    }

    fun selectPrevCar(): CarSpec {
        val all = CarCatalog.ALL
        val prev = all[(selectedCar.id.index + all.size - 1) % all.size]
        selectedCar = prev
        pendingCarId = prev.id
        return prev
    }

    fun cycleMap(): MapId {
        if (lan.mode == LanMode.CLIENT) {
            // Клиент в LAN следует за картой хоста
            return selectedMap
        }
        val next = selectedMap.next()
        selectedMap = next
        pendingMapId = next
        if (lan.mode == LanMode.HOST) {
            lan.setHostMap(next)
        }
        return next
    }

    fun startLanHost(): Int {
        val code = lan.hostRoom(selectedMap)
        return code
    }

    fun joinLanRoom(code: Int, hostIpOptional: String = "") {
        lan.joinRoom(code, hostIpOptional)
    }

    fun notifyTechTuningChanged() {
        techTuningDirty = true
    }

    private fun applyLocalTech(carId: CarId) {
        techTuningDirty = false
        carCustomization.copyTech(carId, localTech)
        car.applyTechTuning(
            localTech.powerPct / 100f, localTech.stiffnessPct / 100f,
            localTech.extraSteerDeg.toFloat(), localTech.lsdPct / 100f,
            localTech.brakeBiasPct / 100f
        )
    }

    fun notifyCarTuningChanged() {
        tuningDirty = true
    }

    private fun applyActiveTuningTo(asm: CarAssembly?, carId: CarId) {
        carCustomization.copyConfig(carId, tmpPaintCfg)
        if (asm == null) return
        tmpPaintCfg.stance.applyTo(asm)
        val details = tmpPaintCfg.details
        asm.applyDetails(details.rimColorIdx, details.caliperColorIdx, details.windowTintPct, texManager.whiteTexId)
        if (tmpPaintCfg.isStock) {
            asm.applyPaint(true, 1f, 1f, 1f, PaintFinish.METALLIC, texManager.whiteTexId)
        } else {
            tmpPaintCfg.toLinearRgb(tmpPaintLin)
            asm.applyPaint(false, tmpPaintLin[0], tmpPaintLin[1], tmpPaintLin[2], tmpPaintCfg.finish, texManager.whiteTexId)
        }
    }

    fun disconnectLan() {
        lan.disconnect()
        driftEffects.resetAllRemote()
        synchronized(remoteCopyLock) {
            hudRemoteCount = 0
        }
    }

    fun enterGarageMode() {
        gameMode = GameMode.GARAGE
        pendingEnterGarage = true
        pendingStartDrive = false
    }

    fun startDrivingMode() {
        gameMode = GameMode.DRIVING
        pendingStartDrive = true
        pendingEnterGarage = false
    }

    private fun obtainCarAssembly(carId: CarId): CarAssembly? {
        val idx = carId.index
        assemblyPool[idx]?.let { return it }
        val spec = CarCatalog.byId(carId)
        val loaded = try {
            CarAssembly.load(context.assets, texManager, spec)
        } catch (_: Throwable) {
            null
        }
        if (loaded != null) {
            assemblyPool[idx] = loaded
        }
        return loaded
    }

    private fun currentSpawnSlot(): Int {
        return if (lan.isActive && lan.localSlot in 0 until LocalMultiplayer.MAX_PLAYERS) lan.localSlot else -1
    }

    private fun loadSelectedCar(spec: CarSpec, releaseOldGlResources: Boolean = true) {
        // В одиночной игре освобождаем старые модели из пула; в LAN оставляем пул общим для соперников
        if (releaseOldGlResources && !lan.isActive) {
            for (i in assemblyPool.indices) {
                if (i != spec.id.index) {
                    assemblyPool[i]?.release(texManager)
                    assemblyPool[i] = null
                }
            }
        }
        carAssembly = null

        selectedCar = spec
        car.applyCarSpec(spec)
        sound.setCar(spec.id)
        exhaustFlame.setExhaustTips(spec.exhaustTipXs, spec.exhaustTipY, spec.exhaustTipZ, spec.exhaustFlameRadiusScale)
        orbitalCamera.setVehicleFraming(
            chaseDist = spec.chaseCamDist,
            garageDist = spec.garageCamDist,
            wheelZ = spec.wheelCamFocusZ,
            eyeLocalX = spec.fpvEyeX,
            eyeLocalY = spec.fpvEyeY,
            eyeLocalZ = spec.fpvEyeZ,
            eyePitchDeg = spec.fpvPitchDeg
        )

        carAssembly = try {
            loadError = null
            val existing = assemblyPool[spec.id.index]
            val asm = existing ?: CarAssembly.load(context.assets, texManager, spec).also {
                assemblyPool[spec.id.index] = it
            }
            car.applyWheelMounts(asm.wheelMounts)
            asm
        } catch (t: Throwable) {
            loadError = "GLB ERROR (${spec.displayName}): ${t.message}"
            null
        }
        car.reset(currentSpawnSlot())
        physicsAccumulator = 0f
        driftEffects.reset()
        sparksEffect.reset()
        exhaustFlame.reset()
        tuningDirty = false
        applyLocalTech(spec.id)
        applyActiveTuningTo(carAssembly, spec.id)
        carAssembly?.syncFromPhysics(car.physics, braking = false, reversing = false, headlightsOn = true, dt = 0.016f)
    }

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
uniform int uQualityTier;
uniform float uHdr;
uniform vec3 uExposure;
uniform float uContrast;
uniform float uIsTouge;
out vec4 outColor;
${NightShader.DISPLAY}
${NightShader.HORIZON}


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

void main() {
    vec3 dir = normalize(uFwd + uRight * (vNdc.x * uAspect * uTanFov) + uUp * (vNdc.y * uTanFov));
    float y = clamp(dir.y, 0.0, 1.0);

    vec3 horizon = nightHorizon(dir, uIsTouge);
    vec3 middle = mix(vec3(0.0041, 0.0071, 0.0155), vec3(0.019, 0.043, 0.097), uIsTouge);
    vec3 zenith = mix(vec3(0.0011, 0.0021, 0.0061), vec3(0.0037, 0.0095, 0.029), uIsTouge);
    float skyFade = exp(-y * mix(7.4,9.8,uIsTouge));
    vec3 col = mix(middle, horizon, skyFade);
    col = mix(col, zenith, smoothstep(0.09, 0.87, y));
    float facing = max(dot(dir, vec3(-0.57346,0.0,0.81923)),0.0);
    float east = facing*facing;
    east *= east;
    float afterglow = east * (1.0 - smoothstep(0.04,0.35,y)) * uIsTouge;
    col += vec3(0.061,0.019,0.008) * afterglow * smoothstep(0.0,0.10,y);

    // Облачный слой над городом подсвечен снизу. Над перевалом видна
    // тёплая нижняя кромка под холодным верхним ярусом.
    if (y > 0.005) {
        vec2 uv = dir.xz * mix(vec2(1.31,1.78),vec2(1.16,1.90),uIsTouge) / (y+0.16);
        uv += vec2(0.0021,0.0013)*uTime;
        uv = mat2(0.92,0.39,-0.39,0.92)*uv;
        float body = noise2(uv);
        float cloud = body;
        if (uQualityTier >= 1) {
            vec2 detail = mat2(2.08,1.21,-1.21,2.08)*uv + vec2(7.8,4.1) + body*0.41;
            cloud = body*0.60 + noise2(detail)*0.40;
            if (uQualityTier >= 2) {
                float filaments = noise2(detail*vec2(2.12,2.84) - vec2(0.0015,0.0)*uTime);
                cloud = mix(cloud,filaments,0.185);
                if (uQualityTier == 3) cloud = mix(cloud,noise2(detail*5.7),0.053);
            }
        }
        float low = 1.0 - smoothstep(0.04,0.49,y);
        float threshold = mix(0.34,0.41,uIsTouge);
        float cover = smoothstep(threshold,threshold+0.30,cloud) * smoothstep(0.005,0.084,y);
        vec3 underLight = horizon * low * mix(0.64,0.095,uIsTouge);
        col = mix(col, col * mix(0.64,0.41,uIsTouge) + underLight, cover);
        float rim = cover*(1.0-cover)*4.0;
        col += vec3(0.078,0.034,0.014) * afterglow * rim;
        if (uQualityTier >= 2 && uIsTouge > 0.5 && y > 0.16) {
            // Редкие звёзды с угловым сглаживанием, привязаны к направлению взгляда.
            vec2 p = dir.xz * (91.0 / (0.42+y));
            vec2 pf = fract(p)-0.5;
            float w = clamp(length(fwidth(p)),0.04,0.7);
            float star = smoothstep(0.987,1.0,hash21(floor(p)));
            star *= (1.0-smoothstep(0.0,0.055+w*0.58,length(pf))) * min(1.0,0.14/w);
            col += vec3(0.095,0.109,0.14) * (star*(1.0-cover)*smoothstep(0.16,0.57,y));
        }
    }
    if (uHdr < 0.5) col = nightDisplay(col, uExposure, uContrast) + nightDither(gl_FragCoord.xy);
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
out highp vec2 vRoad;
flat out highp float vWallKey;
uniform highp vec4 uRoadPortals;
void main() {
    vec2 inside = min(vec2(aUv.y) - uRoadPortals.xz, uRoadPortals.yw - vec2(aUv.y));
    // Координата плоскости стены постоянна на всём фасаде, в том числе на угловых секциях.
    vWallKey = floor(dot(aNrm, aPos) * 2.0 + 0.5) + dot(aNrm.xz, vec2(71.0, 43.0));
    vRoad = vec2(abs(aUv.x), smoothstep(-2.0, 12.0, max(inside.x, inside.y)));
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
uniform sampler2D uRoadNormal;
in highp vec2 vRoad;
flat in highp float vWallKey;
uniform highp vec4 uRoadPortals;
uniform sampler2D uRoadRough;
uniform sampler2D uRoadWear;
uniform sampler2D uSoil;
uniform highp samplerCube uPassEnv;
uniform float uUseRoadPbr;
uniform float uWetEnabled;
uniform float uMicroDetail;
uniform int uQualityTier;
uniform float uHdr;
uniform vec3 uExposure;
uniform float uContrast;
uniform float uTunnelFactor;

uniform int uLampCount;
uniform int uNeonCount;
uniform vec3 uLamps[8];
uniform vec3 uLampCols[8];
uniform vec3 uNeonPos[6];
uniform vec3 uNeonCol[6];
uniform vec3 uHeadL;
uniform vec3 uHeadR;
uniform vec3 uHeadDir;
uniform vec3 uHeadLeft;
uniform vec3 uTailPos;
uniform float uTailHalf;
uniform float uBrake;
uniform float uReverse;
uniform vec3 uFlamePos;
uniform float uFlameInt;
uniform mat4 uLightVP;
uniform highp sampler2DShadow uShadowMap;
uniform float uShadowEnabled;
uniform highp vec2 uShadowTexel; // x = шаг UV, y = метры на тексель
uniform int uShadowPcfMode;
uniform float uIsTouge;

out vec4 outColor;
${NightShader.DISPLAY}
${NightShader.HORIZON}
${NightShader.AIR}


float hash21(vec2 p) {
    p = fract(p * vec2(127.1, 311.7));
    p += dot(p, p + 34.53);
    return fract(p.x * p.y);
}

const vec3 SUN_DIR = vec3(-0.360704, 0.721408, 0.591154);
const vec2 VOGEL_12[12] = vec2[12](
    vec2(-0.022243,  0.202909),
    vec2(-0.208992, -0.285171),
    vec2( 0.447632,  0.089213),
    vec2(-0.461848,  0.279935),
    vec2( 0.171738, -0.587798),
    vec2( 0.298957,  0.607419),
    vec2(-0.685695, -0.267375),
    vec2( 0.737118, -0.285758),
    vec2(-0.373136,  0.754389),
    vec2(-0.247851, -0.854539),
    vec2( 0.798989,  0.486433),
    vec2(-0.960438,  0.189453)
);

float calcShadow(vec3 worldPos, vec3 n) {
    if (uShadowEnabled < 0.5 || uShadowPcfMode <= 0) return 1.0;
    float ndl = max(dot(n, SUN_DIR), 0.0);
    float normalOff = min(0.065, uShadowTexel.y * mix(0.88, 0.23, ndl));
    vec4 ls = uLightVP * vec4(worldPos + n * normalOff, 1.0);
    vec3 proj = ls.xyz / max(ls.w, 0.0001) * 0.5 + 0.5;
    if (proj.z < 0.002 || proj.z > 0.998 || proj.x < 0.01 || proj.x > 0.99 || proj.y < 0.01 || proj.y > 0.99) return 1.0;

    float bias = (0.002 + uShadowTexel.y * mix(0.98, 0.24, ndl)) / 92.0;
    float refZ = proj.z - bias;
    float sum = 0.0;

    if (uShadowPcfMode == 1) {
        sum = texture(uShadowMap, vec3(proj.xy, refZ));
    } else if (uShadowPcfMode == 2) {
        vec2 t = vec2(uShadowTexel.x * 0.68);
        sum += texture(uShadowMap, vec3(proj.xy + vec2(-t.x, -t.y), refZ));
        sum += texture(uShadowMap, vec3(proj.xy + vec2( t.x, -t.y), refZ));
        sum += texture(uShadowMap, vec3(proj.xy + vec2(-t.x,  t.y), refZ));
        sum += texture(uShadowMap, vec3(proj.xy + vec2( t.x,  t.y), refZ));
        sum *= 0.25;
    } else {
        float filterR = uShadowTexel.x * 1.85;
        for (int i = 0; i < 12; i++) {
            sum += texture(uShadowMap, vec3(proj.xy + VOGEL_12[i] * filterR, refZ));
        }
        sum *= 0.0833333;
    }

    float edgeFade = smoothstep(0.01, 0.14, min(min(proj.x, 1.0 - proj.x), min(proj.y, 1.0 - proj.y)));
    return mix(1.0, sum, edgeFade);
}

float cookTorranceSpec(float ndh, float ndv, float ndl, float rough) {
    float a = max(rough * rough, 0.025);
    float a2 = a * a;
    float denomD = ndh * ndh * (a2 - 1.0) + 1.0;
    float D = a2 / (3.14159 * denomD * denomD + 0.0001);
    float k = (rough + 1.0);
    k = (k * k) * 0.125;
    float gv = ndv / (ndv * (1.0 - k) + k);
    float gl = ndl / (ndl * (1.0 - k) + k);
    return min((D * gv * gl) / (4.0 * ndv * ndl + 0.001), 3.6);
}

vec3 decodeFixtureColor(float codeU) {
    if (codeU < 0.15) return vec3(1.0, 0.84, 0.60);
    if (codeU < 0.35) return vec3(0.92, 0.96, 1.0);
    if (codeU < 0.55) return vec3(1.0, 0.54, 0.14);
    if (codeU < 0.75) return vec3(0.76, 0.88, 1.0);
    return vec3(1.0, 0.16, 0.14);
}

${NightShader.BEAM}

// Покрытие пикселя узкой полосой, включая случай, когда видны сразу оба края.
float roadStripe(float d, float halfWidth, float aa) {
    return clamp((halfWidth + aa - abs(d)) / (2.0 * aa), 0.0, min(1.0, halfWidth / aa));
}

// Узкая поперечная и широкая продольная составляющие блика.
// Оси строятся один раз на фрагмент, центр привязан к отражённому лучу.
float wetStreak(vec3 lightDir, vec3 reflection, vec3 across, vec3 along) {
    float facing = max(dot(lightDir, reflection), 0.0);
    float a = dot(lightDir, across);
    float b = dot(lightDir, along);
    float lobe = facing / (1.0 + a * a + b * b);
    return lobe * lobe;
}

vec3 applyConcreteMicroBump(vec3 nIn, vec3 worldPos, float strength) {
    vec2 bUv = (abs(nIn.x) > 0.5) ? worldPos.zy : worldPos.xy;
    vec2 tilt = texture(uNormalDetail, bUv * 0.42).rg * 2.0 - 1.0;
    vec3 tAxis = normalize(cross(vec3(0.0, 1.0, 0.0), nIn) + vec3(0.0001, 0.0, 0.0));
    vec3 bAxis = cross(nIn, tAxis);
    return normalize(nIn + (tAxis * tilt.x + bAxis * tilt.y) * strength);
}

vec3 applyRoadPbrNormal(vec3 geomN, vec3 worldPos, vec2 uv, float strength) {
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
    vec3 mapN = texture(uRoadNormal, uv).xyz * 2.0 - 1.0;
    mapN.xy *= strength;
    float lenSq = dot(mapN, mapN);
    if (lenSq < 1e-5) return geomN;
    return normalize(tbn * (mapN * inversesqrt(lenSq)));
}

void main() {
    vec3 n = normalize(vNrm);
    if (!gl_FrontFacing) n = -n;
    vec3 toCam = uCam - vWorld;
    float camDist = length(toCam);
    vec3 viewDir = toCam / max(camDist, 0.0001);

    // Внешние хребты имеют отдельную UV-метку. Только свет неба и воздух,
    // без теневой карты, выборок пород и цикла локальных источников.
    if (uMatType == 22 && vUv.x < -1.5) {
        float flank = clamp(dot(vNrm,vec3(-0.56225,0.20080,0.80322)),0.0,1.0);
        vec3 ridge = mix(vec3(0.0045,0.011,0.018),vec3(0.014,0.027,0.043),vUv.y);
        ridge += vec3(0.033,0.016,0.008)*flank*flank;
        vec3 col = nightAir(ridge,vWorld,uCam,-viewDir,camDist,1.0,0.0,uTime,uQualityTier);
        if (uHdr < 0.5) col = nightDisplay(col,uExposure,uContrast) + nightDither(gl_FragCoord.xy);
        outColor = vec4(col,1.0);
        return;
    }
    vec3 baseCol = vec3(0.08);
    vec3 emiCol = vec3(0.0);
    float rough = 0.68;
    float specStr = 0.20;
    float wetness = 0.0;
    float sparkle = 0.0;
    float paintMask = 0.0;
    float surfaceGrain = 1.0;
    vec3 planeN = n;

    if (uMatType == 0) {
        // У площадок перед зданиями UV в [0,1]. Исключаем их из дорожного профиля.
        float trackMask = step(2.0, vRoad.x);
        vec2 metres = mix(vWorld.xz, vUv, trackMask);
        float d = metres.x;
        float s = metres.y;
        float ax = abs(d);
        float hw = max(vRoad.x, 6.2);
        float cover = vRoad.y * trackMask;
        float edge = mix(min(8.50, hw - 1.05), 3.85 + (hw - 6.2) * 0.32, uIsTouge);
        float laneW = edge * mix(0.5, 1.0, uIsTouge);
        float aa = max(0.002, fwidth(d) * 0.55);
        float ds = max(0.005, fwidth(s) * 0.55);
        vec2 roadUv = metres / mix(6.0, 4.8, uIsTouge);
        vec3 alb = texture(uAlbedo, roadUv).rgb;
        vec3 macroA = texture(uAux, vWorld.xz * 0.0078).rgb;
        vec3 macroB = texture(uAux, vWorld.xz * 0.025 + vec2(0.41, 0.73)).rgb;
        float pbrRough = (uUseRoadPbr > 0.5) ? texture(uRoadRough, roadUv).r : 0.76;
        vec2 wear = texture(uRoadWear, vec2(d / 24.0 + 0.5, s / 48.0)).rg;
        float grainFade = 1.0 - smoothstep(6.0, 32.0, camDist);
        float grit = (pbrRough - 0.72) * 4.2 + (alb.g - 0.275) * 2.6;
        surfaceGrain = 1.0 - clamp(grit, -0.58, 0.62) * grainFade;

        // Парные следы шин в каждой полосе, с небольшим поперечным разбросом.
        float laneDist = abs(mod(ax, laneW) - 0.5 * laneW);
        float wheel = abs(laneDist - 0.77 + (macroB.g - 0.5) * 0.24);
        float shoulder = smoothstep(edge - 0.23, edge + 0.40, ax);
        float swept = (1.0 - smoothstep(0.08, 0.37, wheel)) * (1.0 - shoulder) * trackMask;
        float margin = hw - ax;
        float dirt = (1.0 - smoothstep(0.06, 0.94, margin + (macroB.g - 0.5) * 0.6)) * trackMask;
        float joinDist = mod(d + 0.5 * laneW, laneW) - 0.5 * laneW;
        float joint = roadStripe(joinDist - 0.18 + 0.09 * (macroB.g - 0.5), 0.021, aa) * (1.0 - shoulder);
        float kerb = roadStripe(margin - 0.43, 0.028, aa);
        float seam = max(joint, kerb) * trackMask;
        float drain = (1.0 - smoothstep(0.41 - aa, 0.44 + aa, margin)) * trackMask * (1.0 - uIsTouge);
        float repair = wear.r * smoothstep(0.24, 0.65, macroA.g);
        float crack = wear.g * (0.55 + 0.45 * macroB.g) * (1.0 - smoothstep(16.0, 62.0, camDist));
        vec3 tint = mix(vec3(0.58, 0.65, 0.79), vec3(0.58, 0.57, 0.56), uIsTouge);
        baseCol = pow(max(alb, vec3(0.0)), vec3(2.2)) * tint;
        baseCol *= (0.78 + 0.24 * macroA.g + 0.18 * macroB.g) * (1.0 - 0.19 * swept);
        baseCol *= 1.0 + 0.17 * shoulder * trackMask - 0.32 * repair;
        baseCol = mix(baseCol, vec3(0.107, 0.113, 0.121) * (0.51 + macroB.g + 0.22 * grit), drain);
        baseCol *= 1.0 - 0.64 * max(crack, seam);
        baseCol += vec3(0.025, 0.017, 0.008) * dirt * (0.4 + macroB.g);

        // Белые линии шириной 15 см. В тоннелях города штрихи переходят в сплошные.
        float phase = abs(mod(s + 1.5, 12.0) - 6.0);
        float dash = 1.0 - smoothstep(3.0 - ds, 3.0 + ds, phase);
        dash = mix(dash, 0.5, smoothstep(1.0, 4.0, ds));
        float separator = max(roadStripe(d, 0.075, aa), roadStripe(ax - edge * 0.5, 0.075, aa));
        float white = max(roadStripe(ax - edge, 0.075, aa), separator * mix(dash, 1.0, cover) * (1.0 - uIsTouge));
        float amber = roadStripe(d, 0.080, aa) * uIsTouge;
        float paint = (0.78 + 0.15 * smoothstep(0.45, 0.74, pbrRough)) * (1.0 - 0.55 * crack) * trackMask;
        paintMask = max(white, amber) * paint;
        baseCol = mix(baseCol, vec3(0.76, 0.79, 0.82), white * paint);
        baseCol = mix(baseCol, vec3(0.78, 0.30, 0.019), amber * paint);

        if (uWetEnabled > 0.5) {
            // Вода собирается у кромки, на уклоне стекает. Порталы привязаны к пути.
            float field = 0.57 * macroA.r + 0.43 * macroB.r;
            float pore = 1.0 - smoothstep(0.43, 0.71, pbrRough);
            float runoff = smoothstep(0.025, 0.14, length(planeN.xz));
            float depth = field + 0.13 * pore + 0.16 * dirt - 0.11 * swept - 0.12 * runoff;
            float pool = smoothstep(0.42, 0.71, depth + 0.14 * (macroB.g - 0.5));
            float film = 0.085 + 0.44 * field + 0.10 * dirt - 0.09 * swept;
            wetness = mix(film, 0.96, pool) * (1.0 - 0.79 * cover)
                    * (1.0 - 0.43 * paintMask) * (1.0 - 0.12 * uIsTouge);
        }

        if (uMicroDetail > 0.5 && uQualityTier >= 1) {
            float strength = (uQualityTier == 1) ? 0.65 : ((uQualityTier == 2) ? 0.84 : 0.95);
            strength = mix(strength, 0.065, wetness) * (1.0 - 0.76 * smoothstep(12.0, 58.0, camDist));
            strength *= (1.0 - paintMask * 0.40) * (1.0 - 0.25 * repair);
            if (uUseRoadPbr > 0.5) {
                n = applyRoadPbrNormal(n, vWorld, roadUv, strength);
            } else {
                vec2 tilt = texture(uNormalDetail, roadUv).rg * 2.0 - 1.0;
                n = normalize(planeN + vec3(tilt.x, 0.0, tilt.y) * (0.24 * strength));
            }
            if (uQualityTier >= 3) {
                float sp = smoothstep(0.71, 0.78, pbrRough) * smoothstep(0.28, 0.44, alb.r);
                sparkle = sp * grainFade * (1.0 - wetness * 0.75) * (1.0 - paintMask) * 0.38;
            }
        }
        baseCol *= 1.0 - 0.42 * wetness * (1.0 - paintMask);
        float dryRough = clamp(pbrRough * (0.90 + 0.20 * macroB.b) - 0.08 * repair - 0.06 * swept, 0.42, 0.92);
        rough = mix(dryRough, 0.135, wetness);
        rough = mix(rough, 0.56, paintMask * (1.0 - wetness * 0.55));
        specStr = mix(0.23, 0.76, wetness);

    } else if (uMatType == 1) {
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        float hGrad = mix(0.84, 1.04, smoothstep(0.0, 22.0, vWorld.y));
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.98)) * 0.84 * hGrad;
        if (uMicroDetail > 0.5 && uQualityTier >= 2 && camDist < 55.0) {
            n = applyConcreteMicroBump(n, vWorld, (uQualityTier >= 3 ? 0.18 : 0.12) * (1.0 - camDist / 55.0));
        }
        rough = 0.82;
        specStr = 0.15;
        if (vUv.y < -126.0 && uIsTouge < 0.5) {
            float row = (vWorld.y - 1.10) * 1.85;
            float bandAA = max(0.01, 0.55 * fwidth(row));
            float channel = roadStripe(fract(row + 0.5) - 0.5, 0.032, bandAA);
            channel = mix(channel, 0.064, smoothstep(0.14, 0.46, bandAA));
            float ribs = (1.0 - smoothstep(0.012, 0.11, bandAA)) * cos(row * 31.41593);
            baseCol = mix(baseCol, vec3(0.19, 0.226, 0.239), 0.68) * (1.0 - 0.56 * channel + 0.065 * ribs);
            rough = 0.52;
            specStr = 0.29;
        }

    } else if (uMatType == 2) {
        bool retaining = uIsTouge > 0.5 && vUv.y >= 15.5;
        vec2 wallM = vec2(vUv.x, vUv.y - 16.0);
        vec3 albTex = texture(uAlbedo, retaining ? wallM * 0.21 : vUv).rgb;
        vec3 barrier = texture(uAux, vWorld.xz * 0.025 + vec2(0.41, 0.73)).rgb;
        float wearMod = 0.86 + 0.23 * barrier.g;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.92)) * wearMod * vec3(0.95, 0.99, 1.05);
        if (uMicroDetail > 0.5 && uQualityTier >= 2 && camDist < 48.0) {
            n = applyConcreteMicroBump(n, vWorld, (uQualityTier >= 3 ? 0.24 : 0.16) * (1.0 - camDist / 48.0));
        }
        float damp = barrier.r * uWetEnabled * (1.0 - uTunnelFactor * 0.65);
        baseCol *= 1.0 - 0.22 * damp;
        rough = mix(0.80, 0.40, damp);
        specStr = mix(0.14, 0.36, damp);
        if (retaining) {
            // Японские бетонные ячейки, следы воды, мох в нижнем шве.
            vec2 cell = vec2(wallM.x * 0.66, wallM.y * 0.83);
            vec2 fw = max(fwidth(cell), vec2(0.002));
            vec2 gap = abs(fract(cell + 0.5) - 0.5);
            float rib = max(roadStripe(gap.x, 0.050, fw.x), roadStripe(gap.y, 0.061, fw.y));
            float nearWall = 1.0 - smoothstep(22.0, 74.0, camDist);
            float runoff = smoothstep(0.28, 0.68, barrier.g + (albTex.r - 0.5) * 0.5);
            float moss = (1.0 - smoothstep(0.05, 1.36, wallM.y)) * (0.40 + 0.60 * runoff);
            float socket = 1.0 - smoothstep(0.039, 0.064 + max(fw.x,fw.y), length(fract(cell) - 0.5));
            baseCol *= mix(vec3(0.76,0.78,0.80),vec3(0.34,0.48,0.25),moss);
            baseCol *= (1.0 + nearWall * (0.48 * rib - 0.61 * socket)) * (1.0 - 0.25 * runoff);
            rough = 0.82 - 0.30 * runoff * uWetEnabled;
            specStr = 0.15 + 0.16 * runoff * uWetEnabled;
        }

    } else if (uMatType == 3) {
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        float lum = dot(albTex, vec3(0.333));
        baseCol = vec3(0.062, 0.070, 0.085) * (0.76 + 0.48 * lum);
        rough = 0.34;
        specStr = 0.68;
        if (uIsTouge > 0.5) {
            if (vUv.x < -18.0) {
                // Выпуклое зеркало использует ту же карту окружения, что и лак машины.
                vec2 disc = vec2(vUv.x + 20.0, vUv.y);
                float radius = length(disc);
                vec3 tangent = vec3(n.z, 0.0, -n.x);
                n = normalize(n + 0.62 * (disc.x * tangent + vec3(0.0, disc.y, 0.0)));
                vec3 reflectedEnv = textureLod(uPassEnv, reflect(-viewDir,n), 0.45).rgb;
                float rim = smoothstep(0.85, 0.91, radius);
                emiCol = mix(pow(max(reflectedEnv,vec3(0.0)),vec3(2.2)) * 3.8, vec3(0.13,0.024,0.002), rim);
                baseCol = mix(vec3(0.045), vec3(0.84,0.145,0.005), rim);
                rough = mix(0.14,0.48,rim);
            } else if (vUv.x > 1300.0) {
                baseCol = vec3(0.84,0.145,0.005);
                emiCol = baseCol * 0.055;
                rough = 0.41;
                specStr = 0.28;
            } else if (vUv.y < -30.0) {
                vec3 water = textureLod(uPassEnv, reflect(-viewDir,n), 2.2).rgb;
                emiCol = water * water * (0.26 + 0.21 * lum);
                baseCol = vec3(0.006,0.016,0.021);
                rough = 0.24;
            } else if (vUv.y >= 7.8) {
                baseCol = vec3(0.29,0.317,0.325) * (0.69 + 0.55 * lum);
                rough = 0.43;
                specStr = 0.54;
            }
        }

    } else if (uMatType == 4) {
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.95)) * 0.84;
        // Матовый шов и мягкий блик на светлой плитке тоннеля.
        float glaze = smoothstep(0.16, 0.60, albTex.g);
        rough = mix(0.70, 0.32, glaze);
        specStr = mix(0.12, 0.38, glaze);
        if (uIsTouge < 0.5) {
            float grout = 1.0 - smoothstep(0.08, 0.37, albTex.g);
            float skirt = 1.0 - smoothstep(1.1, 2.55, vWorld.y);
            float film = texture(uNormalDetail, vec2(vUv.x * 0.43, vUv.y * 0.16)).b;
            baseCol *= 1.0 - skirt * (0.10 + 0.26 * film);
            rough = mix(rough, 0.73, grout);
            float splitS = 0.5 * (uRoadPortals.y + uRoadPortals.z);
            vec3 lampTone = vUv.x * 5.0 < splitS ? vec3(1.0, 0.80, 0.54) : vec3(0.79, 0.91, 1.0);
            emiCol = baseCol * lampTone * (0.046 + 0.055 * glaze);
        }

    } else if (uMatType >= 5 && uMatType <= 12) {
        vec3 albTex = max(texture(uAlbedo, vUv).rgb, vec3(0.0));
        baseCol = albTex * albTex;

        float bldSeed = hash21(vec2(vWallKey, float(uMatType)));
        vec3 bldTint = mix(vec3(0.88, 0.92, 1.00), vec3(1.06, 1.02, 0.96), bldSeed);
        baseCol *= bldTint;

        bool isGlassFacade = (uMatType == 5 || uMatType == 8 || uMatType == 12);

        if (abs(n.y) < 0.55) {
            if (!isGlassFacade && uMicroDetail > 0.5 && uQualityTier >= 2 && camDist < 55.0) {
                n = applyConcreteMicroBump(n, vWorld, (uQualityTier >= 3 ? 0.14 : 0.10) * (1.0 - camDist / 55.0));
            }

            // Число ячеек совпадает с раскладкой каждой из восьми пар текстур.
            vec2 winGrid = vec2(16.0, 16.0);
            if (uMatType == 6) winGrid = vec2(10.0, 14.0);
            if (uMatType == 7) winGrid = vec2(8.0, 14.0);
            if (uMatType == 8) winGrid = vec2(12.0, 18.0);
            if (uMatType == 9) winGrid = vec2(10.0, 10.0);
            if (uMatType == 10) winGrid = vec2(6.0, 12.0);
            if (uMatType == 11) winGrid = vec2(12.0, 10.0);
            if (uMatType == 12) winGrid = vec2(12.0, 16.0);

            vec2 pOff = vec2(0.0);
            if (uQualityTier >= 2) {
                vec3 tAxis = normalize(cross(vec3(0.0, 1.0, 0.0), n) + vec3(0.0001, 0.0, 0.0));
                float pScale = ((uQualityTier >= 3) ? 0.006 : 0.004) * (1.0 - smoothstep(18.0, 72.0, camDist));
                pOff = clamp(vec2(dot(viewDir, tAxis), viewDir.y) * pScale, vec2(-0.009), vec2(0.009));
            }
            vec2 windows = vUv - pOff;
            vec2 cellId = floor(windows * winGrid);
            vec2 footprint = fwidth(windows * winGrid);
            float resolve = 1.0 - smoothstep(0.28, 1.15, max(footprint.x, footprint.y));
            vec3 winEmi = texture(uAux, windows).rgb;
            vec3 winLin = pow(max(winEmi, vec3(0.0)), vec3(1.95));

            float groupSize = isGlassFacade ? 4.0 : 2.0;
            vec2 unitId = vec2(floor(cellId.x / groupSize), cellId.y);
            float grpRnd = hash21(unitId + vec2(bldSeed * 23.0, bldSeed * 41.0));
            float floorRnd = hash21(vec2(bldSeed * 53.0, cellId.y));
            float winRnd = hash21(cellId + vec2(bldSeed * 37.0, bldSeed * 19.0));
            float occupancy = mix(grpRnd, floorRnd, isGlassFacade ? 0.58 : 0.26);
            float activeRooms = smoothstep(0.14, 0.54, occupancy + 0.15 * (winRnd - 0.5));
            float brightness = mix(0.54, (0.55 + 0.45 * winRnd) * activeRooms, resolve);
            float cool = clamp((isGlassFacade ? 0.54 : 0.05) + 0.45 * grpRnd, 0.0, 1.0);
            vec3 tempShift = mix(vec3(1.10, 0.88, 0.68), vec3(0.80, 0.95, 1.09), cool);
            float viewFade = 0.76 + 0.24 * max(dot(n, viewDir), 0.0);
            float street = 1.0 - smoothstep(1.0, 9.0, vWorld.y);
            emiCol = winLin * mix(vec3(1.0), tempShift, resolve) * brightness * viewFade * (0.96 + 0.17 * street);

            // Тёмное ночное стекло отражает только реальный тёмный горизонт (не светится само в темноте!)
            vec3 refl = reflect(-viewDir, n);
            float ry = clamp(refl.y, -0.2, 1.0);
            float fres = pow(1.0 - clamp(dot(n, viewDir), 0.0, 1.0), 3.0);
            vec3 glassSky = mix(vec3(0.012, 0.016, 0.025), vec3(0.004, 0.008, 0.018), clamp(ry, 0.0, 1.0));

            if (isGlassFacade) {
                float sheen = 1.0 - smoothstep(0.0, 0.28, abs(ry + 0.06));
                glassSky += vec3(0.018, 0.022, 0.028) * sheen * (0.45 + bldSeed);
                baseCol = mix(baseCol, glassSky, 0.48 + 0.32 * fres);
                emiCol += glassSky * (0.11 + 0.35 * fres);
                rough = 0.18;
                specStr = 0.90;
            } else {
                baseCol = mix(baseCol, glassSky, 0.16 * fres);
                rough = 0.66;
                specStr = 0.24;
            }
        } else {
            baseCol = vec3(0.042, 0.046, 0.054);
            rough = 0.86;
            specStr = 0.08;
        }

    } else if (uMatType == 13) {
        vec3 signTex = texture(uAlbedo, vUv).rgb;
        vec3 linSign = pow(max(signTex, vec3(0.0)), vec3(1.85));
        baseCol = linSign * 0.18;
        float signChroma = dot(linSign, vec3(0.213, 0.715, 0.072));
        emiCol = mix(linSign, vec3(signChroma), 0.12) * 1.12;
        rough = 0.35;
        specStr = 0.16;

    } else if (uMatType == 14) {
        vec3 signTex = texture(uAlbedo, vUv).rgb;
        if (uIsTouge > 0.5 && vUv.y > 0.75 && vUv.x > 0.5) {
            vec2 q = (vUv - vec2(0.75,0.875)) * vec2(4.0,8.0);
            float arrowD = abs(q.x + 0.37 - 0.69 * abs(q.y));
            float aa = max(0.01, fwidth(arrowD));
            float arrow = 1.0 - smoothstep(0.18 - aa,0.18 + aa,arrowD);
            float border = smoothstep(0.90,0.97,max(abs(q.x),abs(q.y)));
            signTex = mix(vec3(0.98,0.74,0.15),vec3(0.06,0.065,0.061),max(arrow,border));
        }
        vec3 linSign = pow(max(signTex, vec3(0.0)), vec3(1.95));
        baseCol = linSign * 0.44;
        emiCol = linSign * (uIsTouge > 0.5 ? 0.12 : 0.185);
        rough = 0.46;
        specStr = 0.14;

    } else if (uMatType == 15) {
        vec3 fc = decodeFixtureColor(vUv.x);
        baseCol = fc * 0.24;
        emiCol = fc * 2.15;

    } else if (uMatType == 16) {
        float pulse = 0.25 + 0.75 * pow(0.5 + 0.5 * sin(uTime * 3.1 + vWorld.x * 0.07 + vWorld.z * 0.05), 4.0);
        baseCol = vec3(0.25, 0.02, 0.02);
        emiCol = vec3(2.4, 0.10, 0.06) * pulse;

    } else if (uMatType == 17) {
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.98));
        float swWet = clamp(texture(uAux, vWorld.xz * 0.015).r - 0.35, 0.0, 0.65) * uWetEnabled;
        baseCol *= mix(1.0, 0.66, swWet);
        rough = mix(0.78, 0.22, swWet);
        specStr = mix(0.15, 0.70, swWet);
        if (uIsTouge > 0.5) {
            float gravel = smoothstep(0.04, 0.85, vUv.y);
            baseCol *= mix(vec3(0.71, 0.74, 0.76), vec3(0.90, 0.84, 0.68), gravel);
            rough = mix(rough, 0.88, gravel);
            specStr *= 1.0 - 0.72 * gravel;
        }

    } else if (uMatType == 18) {
        // Текстурированные первые этажи Японии: светящиеся витрины Konbini/Раменных/Кафе и матовые стальные рольставни гаражей
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.88));
        float lum = dot(albTex, vec3(0.299, 0.587, 0.114));
        bool isGarageShutter = (vUv.x < 0.25 && vUv.y > 0.50);
        float glowMask = isGarageShutter ? 0.0 : smoothstep(0.46, 0.82, lum);
        emiCol = baseCol * glowMask * 1.05;
        rough = isGarageShutter ? 0.52 : mix(0.48, 0.14, glowMask);
        specStr = isGarageShutter ? 0.58 : mix(0.28, 0.78, glowMask);

    } else if (uMatType == 19) {
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(2.00));
        if (uIsTouge > 0.5) {
            // Тёмный японский кедр и горная хвоя (глубокий холодно-зелёный силуэт в сине-сером тумане)
            baseCol *= vec3(0.58, 0.78, 0.86);
        }
        rough = 0.90;
        specStr = 0.06;

    } else if (uMatType == 20) {
        float v = vUv.y;
        float aa = max(0.002, 0.55 * fwidth(v));
        if (vUv.x < 1.5) {
            baseCol = (vUv.x < 0.5) ? vec3(0.53, 0.56, 0.58) : vec3(0.61, 0.21, 0.018);
            rough = 0.37;
            specStr = 0.30;
        } else {
            // Резиновый компенсатор между стальными полками или щелевая решётка.
            float rib = roadStripe(abs(v - 0.5) - 0.28, 0.105, aa);
            float slat = roadStripe(fract(v * 9.0) - 0.5, 0.19, aa * 9.0);
            slat = mix(slat, 0.38, smoothstep(0.025, 0.07, aa));
            float steel = (vUv.x < 2.5) ? rib : slat;
            baseCol = mix(vec3(0.009, 0.010, 0.014), vec3(0.095, 0.106, 0.118), steel);
            rough = mix(0.84, 0.36, steel);
            specStr = mix(0.08, 0.49, steel);
        }

    } else if (uMatType == 21) {
        // Стрелки, предупреждающие полосы, штриховка и старт.
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.85)) * 0.92;
        float mWet = texture(uAux, vWorld.xz * 0.0078).r * 0.56 * uWetEnabled * (1.0 - uTunnelFactor * 0.76);
        wetness = mWet;
        baseCol *= mix(1.0, 0.78, mWet);
        paintMask = 0.95;
        rough = mix(0.68, 0.20, mWet);
        specStr = mix(0.22, 0.85, mWet);

    } else if (uMatType == 22) {
        // На обрыве сохраняем вертикальный срез даже вдали. После 85 м одна выборка.
        vec3 axis = abs(n);
        vec3 dominant = axis.y >= max(axis.x, axis.z) ? vec3(0.0, 1.0, 0.0)
                      : (axis.x > axis.z ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 0.0, 1.0));
        vec2 face = vWorld.zy * dominant.x + vWorld.xz * dominant.y + vWorld.xy * dominant.z;
        const float macroScale = 0.068;
        vec3 rockSrgb;
        float damp = 0.0;
        if (camDist > 85.0) {
            if (dominant.y > 0.5) rockSrgb = texture(uSoil, face * macroScale).rgb;
            else rockSrgb = texture(uAlbedo, face * macroScale).rgb;
        } else {
            vec3 w = axis * axis;
            w *= w;
            w /= max(w.x + w.y + w.z, 0.0001);
            w = mix(w, dominant, smoothstep(65.0, 85.0, camDist));
            vec2 uvX = vWorld.zy * macroScale;
            vec2 uvY = vWorld.xz * macroScale;
            vec2 uvZ = vWorld.xy * macroScale;
            rockSrgb = texture(uAlbedo, uvX).rgb * w.x
                     + texture(uSoil, uvY).rgb * w.y
                     + texture(uAlbedo, uvZ).rgb * w.z;
            if (camDist < 52.0 && uQualityTier >= 2) {
                vec3 det = texture(uAlbedo, face * 0.23 + vec2(0.37, 0.19)).rgb;
                rockSrgb *= mix(vec3(1.0), vec3(0.73) + 0.81 * det,
                                0.64 * (1.0 - smoothstep(8.0, 52.0, camDist)));
            }
            if (uMicroDetail > 0.5 && uQualityTier >= 1 && camDist < 62.0) {
                float fade = 1.0 - smoothstep(12.0, 62.0, camDist);
                float strength = uQualityTier >= 3 ? 0.55 : (uQualityTier == 2 ? 0.43 : 0.30);
                vec3 tx = texture(uAux, uvX).rgb;
                vec3 ty = texture(uAux, uvY).rgb;
                vec3 tz = texture(uAux, uvZ).rgb;
                damp = dot(vec3(tx.b, ty.b, tz.b), w) * fade * uWetEnabled;
                vec3 pert = vec3(0.0, tx.g, tx.r) * w.x + vec3(ty.r, 0.0, ty.g) * w.y
                          + vec3(tz.r, tz.g, 0.0) * w.z;
                pert = 2.0 * pert - (vec3(1.0) - w);
                n = normalize(n + (pert - n * dot(pert, n)) * (strength * fade));
            }
        }
        vec3 rockLin = pow(rockSrgb, vec3(2.05));
        float vein = sin(dot(vWorld, vec3(0.053, 0.113, -0.037))) *
                      cos(dot(vWorld, vec3(0.027, -0.042, 0.061)));
        float moss = smoothstep(0.58, 0.95, planeN.y + 0.11 * vein);
        damp *= (1.0 - 0.83 * moss);
        vec3 mineral = mix(vec3(0.82, 0.87, 0.96), vec3(0.97, 0.88, 0.76), 0.5 + 0.5 * vein);
        baseCol = rockLin * mix(mineral, vec3(0.79, 0.97, 0.81), moss * (0.69 + 0.27 * vein))
                * (0.94 + 0.15 * vein - 0.23 * damp);
        rough = mix(0.74, 0.88, moss) - 0.38 * damp;
        specStr = mix(0.24, 0.11, moss) + 0.38 * damp;
    }

    // === ГЛУБОКАЯ НОЧЬ БЕЗ СЕРОЙ ЗАСВЕТКИ + ЕСТЕСТВЕННЫЕ ГЛУБОКИЕ ТЕНИ ===
    float shadowFac = (uMatType == 15 || uMatType == 16) ? 1.0 : calcShadow(vWorld, uMatType == 0 ? planeN : n);
    // Дальняя часть проезда уже освещена при подходе к порталу.
    float coverHere = uTunnelFactor;
    if (uMatType == 0) coverHere = vRoad.y;
    else if (uMatType == 4) coverHere = 1.0;
    else if (uMatType == 22 || (uMatType >= 5 && uMatType <= 12)) coverHere = 0.0;
    float openSky = 1.0 - coverHere * 0.75;
    float hemi = 0.5 + 0.5 * n.y;

    // Атмосферная японская ночь: глубокая темнота на дороге, но читаемая 3D-архитектура зданий за счёт уличного отражённого света!
    bool isArchSurf = (uMatType == 1 || uMatType == 2 || uMatType == 3 || (uMatType >= 5 && uMatType <= 12) || uMatType == 17 || uMatType == 18 || uMatType == 19 || uMatType == 22);
    vec3 amb;
    vec3 light;
    if (uIsTouge > 0.5) {
        // Сумеречный горный перевал: холодный сине-серый свет неба + тёплый отсвет заката с горизонта
        vec3 tougeRoadAmb = mix(vec3(0.010, 0.018, 0.026), vec3(0.026, 0.044, 0.062), hemi);
        vec3 tougeEnvAmb = mix(vec3(0.012, 0.022, 0.032), vec3(0.032, 0.056, 0.078), hemi);
        amb = (isArchSurf ? tougeEnvAmb : tougeRoadAmb) * openSky;
        amb *= mix(isArchSurf ? 0.50 : 0.34, 1.0, shadowFac);
        amb += vec3(0.027, 0.018, 0.010) * coverHere;
        if (isArchSurf) {
            // Склоны над дорогой ловят холодный свет неба. Низ ущелья темнее.
            float elevation = smoothstep(-3.0, 42.0, vWorld.y);
            amb *= mix(vec3(0.57,0.69,0.79),vec3(1.04,1.06,1.10),elevation);
        }

        vec3 sunsetDir = vec3(-0.56225, 0.20080, 0.80322);
        float sunsetDif = max(dot(n, sunsetDir), 0.0) * (isArchSurf ? 0.12 : 0.09) * openSky * shadowFac;
        float coolSkyDif = max(dot(n, SUN_DIR), 0.0) * (isArchSurf ? 0.11 : 0.07) * openSky * shadowFac;
        light = amb + vec3(0.90, 0.50, 0.245) * sunsetDif + vec3(0.48, 0.69, 0.96) * coolSkyDif;
    } else {
        vec3 roadAmb = mix(vec3(0.0055, 0.0062, 0.0092), vec3(0.013, 0.015, 0.022), hemi);
        vec3 archAmb = mix(vec3(0.011, 0.013, 0.020), vec3(0.024, 0.031, 0.048), hemi);
        // Мягкий отражённый свет ночных улиц, витрин и асфальта снизу на нижние этажи, балконы и навесы зданий
        float streetBounceMask = exp(-max(vWorld.y, 0.0) * 0.075) * (0.45 + 0.55 * (1.0 - max(n.y, 0.0)));
        vec3 streetBounce = vec3(0.0);
        if (isArchSurf) {
            float tower = smoothstep(8.0,82.0,vWorld.y);
            float face = 0.5 + 0.5*dot(n.xz,vec2(0.80,0.60));
            streetBounce = mix(vec3(0.020,0.026,0.036),vec3(0.044,0.024,0.012),face)*streetBounceMask;
            archAmb *= mix(vec3(0.92,0.94,1.0),vec3(0.61,0.73,0.89),tower);
        }

        amb = ((isArchSurf ? archAmb : roadAmb) + streetBounce) * openSky;
        amb *= mix(isArchSurf ? 0.45 : 0.28, 1.0, shadowFac);
        vec3 boreLight = vec3(0.025, 0.018, 0.011);
        if (uMatType == 0 && vUv.y > uRoadPortals.z && uRoadPortals.z > 0.0) boreLight = vec3(0.016, 0.021, 0.026);
        amb += boreLight * coverHere;

        float dif = max(dot(n, SUN_DIR), 0.0) * (isArchSurf ? 0.14 : 0.08) * openSky * shadowFac;
        light = amb + vec3(0.70, 0.78, 0.92) * dif;
    }
    vec3 specTotal = vec3(0.0);

    float ndv = max(dot(n, viewDir), 0.001);
    bool roadSurface = uMatType == 0 || uMatType == 21;
    bool wetSurface = roadSurface && wetness > 0.025;
    vec3 reflected = vec3(0.0);
    vec3 across = vec3(0.0);
    vec3 along = vec3(0.0);
    float roadFres = 0.0;
    float reflectionGain = 0.0;
    if (wetSurface) {
        // Два слоя. Зерно влияет на рассеяние, водяная плёнка почти параллельна полотну.
        vec3 waterN = normalize(mix(planeN, n, 0.18 - 0.12 * wetness));
        float grazing = 1.0 - clamp(dot(waterN, viewDir), 0.0, 1.0);
        float g2 = grazing * grazing;
        roadFres = 0.0204 + 0.9796 * g2 * g2 * grazing;
        reflected = reflect(-viewDir, waterN);
        vec3 side = cross(waterN, reflected);
        float sideSq = dot(side, side);
        if (sideSq < 0.0001) side = cross(waterN, vec3(1.0, 0.0, 0.0));
        side = normalize(side);
        float blur = rough * rough;
        across = side / (0.034 + 0.15 * blur);
        along = cross(reflected, side) / (0.318 + 0.41 * blur);
        float tierGain = (uQualityTier == 1) ? 0.68 : 1.0;
        reflectionGain = wetness * tierGain * (0.21 + 0.79 * roadFres) * surfaceGrain;
    }

    // 1. Уличные фонари (пропускаем цикл за 130м для снижения нагрузки на GPU на дальних горах)
    float groundShadowMod = (uMatType == 0 || uMatType == 17 || uMatType == 20 || uMatType == 21) ? mix(0.45, 1.0, shadowFac) : mix(0.82, 1.0, shadowFac);
    if (camDist < 130.0) {
    for (int i = 0; i < 8; i++) {
        if (i >= uLampCount) break;
        vec3 toL = uLamps[i] - vWorld;
        float d2 = dot(toL, toL);
        if (d2 >= 2500.0) continue;
        float dist = sqrt(max(d2, 0.01));
        float radialFade = (1.0 - smoothstep(10.0, 50.0, dist));
        vec3 lDir = toL / dist;
        // Направленный вниз плафон уличного фонаря: ярко под столбом, темно выше уровня ламп!
        float downCone = mix(smoothstep(-0.26, 0.36, lDir.y), 1.0, coverHere * 0.85);
        float skirt = smoothstep(0.12,0.67,lDir.y);
        float pool = mix(0.78 + 0.28 * skirt, 1.0, coverHere);
        float att = (radialFade * downCone * pool) / (1.0 + d2 * 0.0135);
        float ndl = max(dot(n, lDir), 0.0);
        vec3 lCol = uLampCols[i];
        if (uIsTouge > 0.5) lCol *= vec3(1.04,0.97,0.91);
        else lCol *= vec3(0.975,0.994,1.02);
        light += lCol * ndl * att * 1.95 * groundShadowMod;

        if (ndl > 0.0) {
            vec3 hDir = normalize(lDir + viewDir);
            float ndh = max(dot(n, hDir), 0.0);
            float ct = cookTorranceSpec(ndh, ndv, ndl, rough);
            specTotal += lCol * ct * ndl * att * specStr * groundShadowMod * (uMatType == 0 ? (0.35 + 0.65 * roadFres) : 0.30);

            if (wetSurface) {
                float streak = (uQualityTier >= 2) ? wetStreak(lDir, reflected, across, along)
                    : 0.55 * smoothstep(0.925, 1.0, dot(lDir, reflected));
                specTotal += lCol * (streak * att * groundShadowMod * reflectionGain * 3.64);
            }
            if (sparkle > 0.01) {
                specTotal += lCol * pow(ndh, 18.0) * att * sparkle * 0.85;
            }
        }
    }
    }

    // 2. До 6 ближайших вывесок, витрин Konbini/раменных и автоматов: освещают фасады, балконы, тротуары и отражаются в мокром асфальте!
    for (int i = 0; i < 6; i++) {
        if (i >= uNeonCount) break;
        vec3 toN = uNeonPos[i] - vWorld;
        float d2 = dot(toN, toN);
        if (d2 >= 1444.0) continue;
        float dist = sqrt(max(d2, 0.01));
        float nFade = (1.0 - smoothstep(8.0, 38.0, dist));
        float att = nFade / (1.0 + d2 * 0.013);
        vec3 nDir = toN / dist;
        float ndl = max(dot(n, nDir), 0.0);
        light += uNeonCol[i] * ndl * att * 0.92 * groundShadowMod;
        if (wetSurface && uQualityTier >= 2) {
            float streak = wetStreak(nDir, reflected, across * 0.76, along);
            specTotal += uNeonCol[i] * (streak * att * groundShadowMod * reflectionGain * 2.26);
        }
    }

    // 3. Тот же азимут неба, что в skyFS. Направление света задают реальные лампы сцены.
    if (wetSurface) {
        vec3 horizon = nightHorizon(reflected, uIsTouge);
        vec3 highSky = mix(vec3(0.003, 0.006, 0.014), vec3(0.013, 0.030, 0.058), uIsTouge);
        vec3 streetRefl = mix(horizon, highSky, smoothstep(0.01, 0.44, reflected.y));
        streetRefl *= mix(1.0, 0.56, uIsTouge);
        float roadCover = (uMatType == 0) ? vRoad.y : uTunnelFactor;
        float skyAccess = (1.0 - 0.95 * roadCover) * (0.44 + 0.56 * shadowFac);
        specTotal += streetRefl * (skyAccess * reflectionGain);
    }

    // 4. СБАЛАНСИРОВАННЫЕ ПЕРЕДНИЕ ФАРЫ (ранний выход за 84м экономит расчёт на далёких горах)
    if (camDist < 84.0) {
        bool isRoadLike = (uMatType == 0 || uMatType == 17 || uMatType == 20 || uMatType == 21);
        float headRaw = lowBeam(vWorld, n, uHeadL, isRoadLike, false)
                      + lowBeam(vWorld, n, uHeadR, isRoadLike, false);
        float headSum = headRaw / (1.0 + headRaw * 0.35);
        if (uMatType == 20 && vUv.x < 1.5) {
            vec3 toBeam = (uHeadL + uHeadR) * 0.5 - vWorld;
            float align = dot(toBeam, viewDir) * inversesqrt(max(0.001, dot(toBeam, toBeam)));
            emiCol += baseCol * (headSum * 4.2 * smoothstep(0.86, 0.997, align));
        }
        vec3 headCol = vec3(0.96, 0.985, 1.0);
        if (roadSurface) {
            // Ограничиваем яркость только вклада проектора. Фактура полотна
            // и границы краски сохраняются при наложении обоих пучков.
            float fill = headSum * mix(3.45, 1.14, paintMask);
            light += headCol * fill;
            float backscatter = (0.006 + 0.024 * wetness) * (1.0 - paintMask);
            specTotal += headCol * headSum * (backscatter + sparkle * 0.14);
        } else {
            light += headSum * headCol * (uMatType == 14 ? 1.90 : 2.34);
        }
    }

    // 5. Габариты и торможение. Убираем засветку впереди заднего бампера.
    vec3 toT = uTailPos - vWorld;
    float dt2 = dot(toT, toT);
    if (dt2 < 400.0) {
        float aft = smoothstep(-0.20, 0.60, dot(toT, uHeadDir));
        float tailAtt = aft / (1.0 + dt2 * 0.26);
        float tailBoost = mix(0.46, 2.32, uBrake);
        vec3 tailCol = vec3(1.0, 0.026, 0.009) * tailBoost + vec3(0.78, 0.81, 0.80) * uReverse;
        vec3 tailDir = toT * inversesqrt(max(dt2, 0.01));
        light += tailCol * max(dot(n, tailDir), 0.0) * tailAtt;
        if (wetSurface && uQualityTier >= 2 && aft > 0.0) {
            vec3 offset = uHeadLeft * uTailHalf;
            vec3 l = toT + offset;
            vec3 r = toT - offset;
            l *= inversesqrt(max(dot(l, l), 0.001));
            r *= inversesqrt(max(dot(r, r), 0.001));
            float pair = wetStreak(l, reflected, across * 0.52, along)
                       + wetStreak(r, reflected, across * 0.52, along);
            specTotal += tailCol * (pair * tailAtt * reflectionGain * 1.85);
        } else if (wetSurface && uQualityTier == 1) {
            specTotal += tailCol * (wetStreak(tailDir, reflected, across * 0.35, along) * tailAtt * reflectionGain);
        }
    }

    if (uFlameInt > 0.02) {
        vec3 toF = uFlamePos - vWorld;
        float df2 = dot(toF, toF);
        if (df2 < 256.0) {
            float fAtt = 1.0 / (1.0 + df2 * 0.36);
            vec3 fDir = toF * inversesqrt(max(df2, 0.01));
            vec3 blueCol = vec3(0.16, 0.56, 1.0);
            light += blueCol * max(dot(n, fDir), 0.0) * fAtt * uFlameInt * 1.9;
            if (uMatType == 0 && wetness > 0.08) {
                vec3 hF = normalize(fDir + viewDir);
                specTotal += blueCol * pow(max(dot(n, hF), 0.0), 36.0) * fAtt * uFlameInt * wetness * 1.35;
            }
        }
    }

    vec3 col = baseCol * light + specTotal + emiCol;
    if (uMatType == 14) {
        col = min(col, vec3(0.68));
    } else if (uMatType == 13) {
        // Сохраняем чёткую читаемость неоновых вывесок без пересвета в белое пятно
        float maxS = max(max(col.r, col.g), col.b);
        if (maxS > 2.10) col *= 2.10 / maxS;
    }

    col = nightAir(col, vWorld, uCam, -viewDir, camDist, uIsTouge, uTunnelFactor, uTime, uQualityTier);
    if (uHdr < 0.5) col = nightDisplay(col, uExposure, uContrast) + nightDither(gl_FragCoord.xy);
    outColor = vec4(col, 1.0);
}
"""

    // === 3. ШЕЙДЕР NISSAN SILVIA S15 (ДВУХСЛОЙНЫЙ GGX МЕТАЛЛИК + CLEARCOAT + MICRO-FLAKE + TOKYO NIGHT IBL) ===
    private val modelVS = """#version 300 es
uniform mat4 uVP;
uniform mat4 uModel;
uniform highp mat4 uBodyToWorld;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
layout(location = 2) in vec2 aUv;
out vec3 vWorld;
out vec3 vLocalPos;
out vec3 vNrm;
out vec2 vUv;
void main() {
    vec4 w = uModel * vec4(aPos, 1.0);
    vWorld = w.xyz;
    // Общее пространство автомобиля для всех узлов, включая поворотные колёса.
    vLocalPos = (w.xyz - uBodyToWorld[3].xyz) * mat3(uBodyToWorld);
    vNrm = mat3(uModel) * aNrm;
    vUv = aUv;
    gl_Position = uVP * w;
}
"""

    private val modelFS = """#version 300 es
precision highp float;
in vec3 vWorld;
in vec3 vLocalPos;
in vec3 vNrm;
in vec2 vUv;

// Полные PBR-карты glTF 2.0 + кубическая карта окружения Токио (OpenGL ES 3.0, texture units 0..7)
uniform sampler2D uTex;                // unit 0: Base Color (sRGB -> linear)
uniform float uHasTex;
uniform sampler2D uMetalRoughTex;      // unit 1: Metallic (B) + Roughness (G), LINEAR
uniform float uHasMetalRoughTex;
uniform sampler2D uNormalTex;          // unit 2: Tangent-space Normal Map, LINEAR
uniform float uHasNormalTex;
uniform float uNormalScale;
uniform highp sampler2DShadow uShadowMap; // unit 3: Shadow Map
uniform sampler2D uOcclusionTex;       // unit 4: Ambient Occlusion (R), LINEAR
uniform float uHasOcclusionTex;
uniform float uOcclusionStrength;
uniform sampler2D uEmissiveTex;        // unit 5: Emissive Map (sRGB -> linear)
uniform float uHasEmissiveTex;
uniform sampler2D uClearcoatRoughTex;  // unit 6: KHR_materials_clearcoat Roughness (G), LINEAR
uniform float uHasClearcoatRoughTex;
uniform vec2 uClearcoatUvScale;
uniform float uDetailUvScale;
uniform highp samplerCube uEnvCube;          // unit 7: GGX-Prefiltered Tokyo Night HDR Cubemap (4.0x range)
uniform float uEnvMaxMip;
uniform vec2 uEnvRot;                  // (roadTx, roadTz) — выравнивание отражений трассы и небоскрёбов по дороге

uniform float uIgnoreTexAlpha;
uniform int uAlphaMode;
uniform float uAlphaCutoff;
uniform vec3 uBaseColor;
uniform float uOpacity;
uniform float uMetallic;
uniform float uRoughness;
uniform float uClearcoat;
uniform float uClearcoatRoughness;
uniform vec3 uEmissive;
uniform vec3 uEmissiveBoost;
uniform float uUnlitNightMix;
uniform float uIsCarPaint;
uniform int uMatClass;                 // 0=std, 1=carPaint, 2=glass, 3=rubber, 4=bareMetal, 5=opticalLight
uniform float uFpvGlass;               // 1.0 только для стёкол кабины изнутри в виде от 1 лица
uniform float uIsTouge;                // 1.0 на горном перевале Touge
uniform float uCarGroundY;
uniform vec3 uFlamePos;
uniform float uFlameInt;
uniform vec3 uHeadL;
uniform vec3 uHeadR;
uniform vec3 uHeadDir;
uniform vec3 uHeadLeft;
// 0 = декорация, 1 = локальный автомобиль, 2 = соперник, 3 = гараж.
uniform int uSubject;
uniform highp mat4 uBodyToWorld;
uniform vec4 uFrontArch;
uniform vec4 uRearArch;
uniform vec3 uTailPos;
uniform float uBrake;
uniform mat4 uLightVP;
uniform float uShadowEnabled;
uniform highp vec2 uShadowTexel; // x = шаг UV, y = метры на тексель
uniform int uShadowPcfMode;
uniform float uHdr;
uniform vec3 uExposure;
uniform float uTime;
uniform float uContrast;

uniform vec3 uCam;
uniform int uLampCount;
uniform int uNeonCount;
uniform int uQualityTier;
uniform float uTunnelFactor;
uniform vec3 uLamps[8];
uniform vec3 uLampCols[8];
uniform vec3 uNeonPos[6];
uniform vec3 uNeonCol[6];

out vec4 outColor;
${NightShader.DISPLAY}
${NightShader.HORIZON}
${NightShader.AIR}


const float PI = 3.14159265;

float hash21(vec2 p) {
    p = fract(p * vec2(127.1, 311.7));
    p += dot(p, p + 34.53);
    return fract(p.x * p.y);
}

float hash31(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

vec3 srgbToLinear(vec3 c) {
    vec3 lo = c / 12.92;
    vec3 hi = pow(max((c + 0.055) / 1.055, vec3(0.0)), vec3(2.4));
    return mix(lo, hi, step(vec3(0.04045), c));
}

// === Физически обоснованная BRDF Cook-Torrance (GGX + Smith Geometry + Schlick Fresnel) ===
float distributionGGX(float ndh, float alpha) {
    float a2 = alpha * alpha;
    float h2 = min(ndh * ndh, 1.0);
    float d = (1.0 - h2) + h2 * a2;
    return a2 / max(PI * d * d, 0.0000001);
}

float geometrySmithGGX(float ndv, float ndl, float rough) {
    float r = rough + 1.0;
    float k = (r * r) * 0.125;
    float gv = ndv / (ndv * (1.0 - k) + k);
    float gl = ndl / (ndl * (1.0 - k) + k);
    return gv * gl;
}

vec3 fresnelSchlick(float cosTheta, vec3 F0) {
    float t = clamp(1.0 - cosTheta, 0.0, 1.0);
    float t2 = t * t;
    return F0 + (vec3(1.0) - F0) * (t2 * t2 * t);
}

vec3 fresnelSchlickRoughness(float cosTheta, vec3 F0, float rough) {
    float t = clamp(1.0 - cosTheta, 0.0, 1.0);
    float t2 = t * t;
    return F0 + (max(vec3(1.0 - rough), F0) - F0) * (t2 * t2 * t);
}

// Вычисление касательного базиса (cotangent frame) через dFdx/dFdy (ядро OpenGL ES 3.0)
vec3 applyNormalMap(vec3 geomN, vec3 worldPos, vec2 uv) {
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
    mapN.xy *= uNormalScale;
    float lenSq = dot(mapN, mapN);
    if (lenSq < 1e-5) return geomN;
    return normalize(tbn * (mapN * inversesqrt(lenSq)));
}

// Две длинные потолочные панели и боковые рассеиватели. Аналитические
// отражения в локальной системе кузова, с параллаксом при осмотре машины.
vec3 studioPanels(vec3 ray, float rough) {
    vec3 d = ray * mat3(uBodyToWorld);
    float spread = rough * rough;
    float blur = 0.070 + 2.65 * spread;
    vec2 ceiling = vLocalPos.xz + d.xz * ((3.40 - vLocalPos.y) / max(d.y, 0.06));
    float strip = abs(abs(ceiling.x) - 1.42);
    float roof = (1.0 - smoothstep(0.070, 0.18 + blur, strip))
        * (1.0 - smoothstep(2.65, 3.32 + blur, abs(ceiling.y))) * smoothstep(0.06, 0.32, d.y);
    float sideX = abs(d.x);
    vec2 wall = vLocalPos.yz + d.yz * ((3.7 - sign(d.x) * vLocalPos.x) / max(sideX, 0.08));
    float band = abs(wall.x - 1.64 - 0.07 * wall.y);
    float softbox = (1.0 - smoothstep(0.15, 0.46 + blur, band))
        * (1.0 - smoothstep(2.25, 3.6 + blur, abs(wall.y))) * smoothstep(0.10, 0.45, sideX);
    vec3 sideColor = mix(vec3(1.0, 0.84, 0.70), vec3(0.73, 0.87, 1.0), step(0.0, d.x));
    float polish = 1.0 / (1.0 + 12.0 * spread);
    vec3 panels = vec3(2.64, 2.78, 2.99) * roof + sideColor * (1.82 * softbox);
    // Узкая контровая полоса на корме проявляет радиусы на крышке багажника.
    if (uQualityTier >= 2) {
        float back = smoothstep(0.42, 0.94, -d.z)
            * (1.0 - smoothstep(0.024, 0.076 + 0.42 * spread, abs(d.y - 0.30)));
        panels += vec3(1.45, 1.31, 1.21) * back;
    }
    return panels * polish + vec3(0.052, 0.058, 0.069) * smoothstep(-0.45, 0.74, d.y);
}

vec3 sampleCarEnv(vec3 refl, vec3 worldPos, float rough, float tunnelFac) {
    vec3 roadDir = vec3(refl.x * uEnvRot.y - refl.z * uEnvRot.x, refl.y,
                        refl.x * uEnvRot.x + refl.z * uEnvRot.y);
    vec3 envDir = uIsTouge > 0.5 ? refl : roadDir;
    float mip = clamp(rough * uEnvMaxMip, 0.0, uEnvMaxMip);
    vec3 raw = textureLod(uEnvCube, envDir, mip).rgb;
    vec3 env = pow(max(raw, vec3(0.0)), vec3(2.2)) * 4.0;
    if (uSubject == 3) {
        return env * 0.32 + studioPanels(refl, rough);
    }
    if (tunnelFac > 0.001) {
        float blur = rough * rough;
        float strip = abs(abs(roadDir.x) - roadDir.y * 0.42);
        float panel = (1.0 - smoothstep(0.028, 0.098 + blur * 0.55, strip))
                    * smoothstep(0.02, 0.40, roadDir.y);
        float spans = 0.82 + 0.18 * cos(dot(worldPos.xz, uEnvRot) * 0.72 + roadDir.z * 4.0);
        vec3 lamp = mix(vec3(1.0, 0.85, 0.66), vec3(1.0, 0.54, 0.22), uIsTouge);
        vec3 tunnel = vec3(0.019, 0.016, 0.014) + lamp * (panel * spans * 1.45 / (1.0 + 8.0 * blur));
        env = mix(env, tunnel, tunnelFac * 0.94);
    }
    return env;
}

${NightShader.BEAM}

const vec3 SUN_DIR = vec3(-0.360704, 0.721408, 0.591154);
const vec2 VOGEL_8[8] = vec2[8](
    vec2(-0.012291,  0.249698),
    vec2(-0.276444, -0.333285),
    vec2( 0.553800,  0.076192),
    vec2(-0.544069,  0.376150),
    vec2( 0.166789, -0.731219),
    vec2( 0.410097,  0.720639),
    vec2(-0.857926, -0.276519),
    vec2( 0.880170, -0.403485)
);
const vec2 VOGEL_12[12] = vec2[12](
    vec2(-0.022243,  0.202909),
    vec2(-0.208992, -0.285171),
    vec2( 0.447632,  0.089213),
    vec2(-0.461848,  0.279935),
    vec2( 0.171738, -0.587798),
    vec2( 0.298957,  0.607419),
    vec2(-0.685695, -0.267375),
    vec2( 0.737118, -0.285758),
    vec2(-0.373136,  0.754389),
    vec2(-0.247851, -0.854539),
    vec2( 0.798989,  0.486433),
    vec2(-0.960438,  0.189453)
);

float calcModelShadow(vec3 worldPos, vec3 n, bool isVehicleMesh) {
    if (uShadowEnabled < 0.5 || uShadowPcfMode <= 0) return 1.0;
    float ndl = max(dot(n, SUN_DIR), 0.0);
    float texelM = uShadowTexel.y;
    float normalOff = isVehicleMesh ? min(0.029, texelM * mix(0.50, 0.105, ndl))
                                   : min(0.060, texelM * mix(0.86, 0.21, ndl));
    vec4 ls = uLightVP * vec4(worldPos + n * normalOff, 1.0);
    vec3 proj = ls.xyz / max(ls.w, 0.0001) * 0.5 + 0.5;
    vec2 edge = min(proj.xy, vec2(1.0) - proj.xy);
    float border = min(edge.x, edge.y);
    if (proj.z < 0.002 || proj.z > 0.998 || border <= 0.01) return 1.0;
    // Глубина 4..96 м. На стоянке и разных пресетах смещение следует шагу карты.
    float biasM = isVehicleMesh ? 0.0012 + texelM * mix(0.67, 0.135, ndl)
                                : 0.0020 + texelM * mix(0.96, 0.22, ndl);
    float refZ = proj.z - biasM / 92.0;
    float visibility = 0.0;
    if (uShadowPcfMode == 1) {
        visibility = texture(uShadowMap, vec3(proj.xy, refZ));
    } else if (uShadowPcfMode == 2) {
        float filterR = uShadowTexel.x * (isVehicleMesh ? 1.11 : 1.30);
        for (int i = 0; i < 8; i++) {
            visibility += texture(uShadowMap, vec3(proj.xy + VOGEL_8[i] * filterR, refZ));
        }
        visibility *= 0.125;
    } else {
        float filterR = uShadowTexel.x * (isVehicleMesh ? 1.53 : 1.85);
        for (int i = 0; i < 12; i++) {
            visibility += texture(uShadowMap, vec3(proj.xy + VOGEL_12[i] * filterR, refZ));
        }
        visibility *= 0.083333333;
    }
    return mix(1.0, visibility, smoothstep(0.01, 0.14, border));
}

// Двухслойная автомобильная BRDF (Cook-Torrance GGX + Multi-Scatter + Karis Representative-Point Area Reflection + Clearcoat)
// Инварианты (ndv, reflBase, reflCc, fCcOut) вынесены из цикла — идентичный результат без лишних вычислений!
void evalPbrLight(
    vec3 toLight,
    float lightDist,
    float lightRadius,
    vec3 radiance,
    vec3 n,
    vec3 ccN,
    vec3 viewDir,
    float ndv,
    vec3 reflBase,
    vec3 reflCc,
    float fCcOut,
    vec3 albedo,
    vec3 F0,
    vec3 multiScatter,
    float metallic,
    float rough,
    float alpha,
    float cc,
    float ccAlpha,
    bool evalClearcoat,
    float flake,
    inout vec3 outDiff,
    inout vec3 outSpec
) {
    vec3 lDir = toLight / max(lightDist, 0.001);
    float ndl = max(dot(n, lDir), 0.0);
    float ccNdlRaw = max(dot(ccN, lDir), 0.0);
    if (ndl <= 0.0001 && ccNdlRaw <= 0.0001) return;

    float areaSpread = clamp(lightRadius / (2.0 * max(lightDist, 0.8)), 0.0, 0.28);

    vec3 lSpecBase = lDir;
    if (lightRadius > 0.05) {
        vec3 cToRay = dot(toLight, reflBase) * reflBase - toLight;
        vec3 closest = toLight + cToRay * clamp(lightRadius / max(length(cToRay), 1e-4), 0.0, 1.0);
        lSpecBase = closest * inversesqrt(max(dot(closest, closest), 1e-8));
    }
    vec3 hBase = normalize(lSpecBase + viewDir);
    float ndh = max(dot(n, hBase), 0.0);
    float hdv = max(dot(hBase, viewDir), 0.0);
    float ndlSpec = max(dot(n, lSpecBase), 0.0);

    float alphaBase = clamp(alpha + areaSpread * 0.72, 0.003, 1.0);
    float normBase = alpha / alphaBase;
    normBase *= normBase;

    vec3 F = fresnelSchlick(hdv, F0);
    float D = distributionGGX(ndh, alphaBase) * normBase;
    float G = geometrySmithGGX(ndv, max(ndlSpec, 0.001), rough);
    float flakeMask = flake * smoothstep(0.55, 0.96, ndh);
    vec3 specBase = min((D * G) / (4.0 * ndv * max(ndlSpec, 0.001) + 0.001), 4.0) * F * multiScatter * (1.0 + flakeMask * 0.55);

    vec3 kD = (vec3(1.0) - F) * (1.0 - metallic);
    vec3 diffBase = kD * albedo;

    if (evalClearcoat && cc > 0.02) {
        vec3 lSpecCc = lDir;
        if (lightRadius > 0.05) {
            vec3 cToRayCc = dot(toLight, reflCc) * reflCc - toLight;
            vec3 closestCc = toLight + cToRayCc * clamp(lightRadius / max(length(cToRayCc), 1e-4), 0.0, 1.0);
            lSpecCc = closestCc * inversesqrt(max(dot(closestCc, closestCc), 1e-8));
        }
        vec3 hCc = normalize(lSpecCc + viewDir);
        float ccNdl = max(dot(ccN, lSpecCc), 0.0);
        float ccNdh = max(dot(ccN, hCc), 0.0);
        float ccHdv = clamp(dot(hCc, viewDir), 0.0, 1.0);
        float ccLdh = max(dot(lSpecCc, hCc), 0.001);
        float fc1 = 1.0 - ccHdv;
        float fc2 = fc1 * fc1;
        float fCc = (0.04 + 0.96 * (fc2 * fc2 * fc1)) * cc;

        float alphaCc = clamp(ccAlpha + areaSpread * 0.52, 0.0018, 1.0);
        // При расширении блика площадным источником учитываем его площадь один раз.
        float dCcCore = distributionGGX(ccNdh, alphaCc) * (ccAlpha / alphaCc);

        float alphaCcWide = clamp(ccAlpha * 4.2 + areaSpread * 1.15, 0.032, 1.0);
        float normCcWide = ccAlpha / alphaCcWide;
        normCcWide *= normCcWide;
        float dCcWide = distributionGGX(ccNdh, alphaCcWide) * normCcWide;

        float dCc = dCcCore * 0.86 + dCcWide * 0.14;
        float vCc = 0.25 / max(ccLdh * ccLdh, 0.06);
        float specCc = min(dCc * vCc * fCc, 2.65);
        float baseTrans = (1.0 - fCc) * (1.0 - fCcOut * 0.55);
        outDiff += radiance * diffBase * baseTrans * ndl;
        outSpec += radiance * (specBase * baseTrans * ndlSpec + vec3(specCc) * ccNdl);
    } else {
        outDiff += radiance * diffBase * ndl;
        outSpec += radiance * specBase * ndlSpec;
    }
}

void main() {
    vec3 geomN = normalize(vNrm);
    if (!gl_FrontFacing) geomN = -geomN;
    vec3 viewDir = normalize(uCam - vWorld);

    // Быстрый путь для лобового/боковых стёкол изнутри в виде от 1 лица:
    // убирает 12-tap тени и 14 тяжёлых PBR-ламп на 100% экрана (устраняет падение до 10-15 FPS в 1-м лице!)
    if (uFpvGlass > 0.5) {
        float ndvG = clamp(dot(geomN, viewDir), 0.001, 1.0);
        float fg1 = 1.0 - ndvG;
        float fg2 = fg1 * fg1;
        float fresG = 0.03 + 0.36 * (fg2 * fg2 * fg1);
        vec3 reflG = reflect(-viewDir, geomN);
        vec3 envG = sampleCarEnv(reflG, vWorld, 0.04, uTunnelFactor);
        vec3 colG = uBaseColor * 0.04 + envG * (fresG * 0.28);
        if (uHdr < 0.5) {
            colG = nightDisplay(colG, uExposure, uContrast);
        }
        outColor = vec4(colG, clamp(uOpacity + fresG * 0.22, 0.04, 0.34));
        return;
    }

    bool isVehicle = uSubject != 0;
    bool studio = uSubject == 3;

    // 1. Base Color (sRGB -> Linear) и альфа
    vec4 tex = (uHasTex > 0.5) ? texture(uTex, vUv) : vec4(1.0);
    float alpha = (uIgnoreTexAlpha > 0.5) ? uOpacity : (tex.a * uOpacity);
    if (uAlphaMode == 1 && alpha < uAlphaCutoff) discard;

    vec3 albedo = uBaseColor * ((uHasTex > 0.5) ? srgbToLinear(tex.rgb) : vec3(1.0));

    bool isCarPaint = (uMatClass == 1) || (uIsCarPaint > 0.5);
    bool isGlass = (uMatClass == 2);
    bool isRubber = (uMatClass == 3);
    bool isBareMetal = (uMatClass == 4);
    bool isOpticalLight = (uMatClass == 5);
    bool isTrimPlastic = (uMatClass == 6);

    // 2. Metallic-Roughness Map (glTF 2.0: G = Roughness, B = Metallic, строго LINEAR; масштабируется uDetailUvScale для микро-зерна автокраски)
    vec2 detUv = vUv * max(uDetailUvScale, 0.01);
    float metallic = uMetallic;
    float rough = uRoughness;
    if (uHasMetalRoughTex > 0.5) {
        vec4 mrSample = texture(uMetalRoughTex, detUv);
        rough *= mrSample.g;
        metallic *= mrSample.b;
    }
    metallic = clamp(metallic, 0.0, 1.0);
    rough = clamp(rough, 0.038, 0.98);

    // 3. Normal Map (glTF 2.0 tangent-space, LINEAR, активна на MED / HIGH / ULTRA)
    // По спецификации KHR_materials_clearcoat (как в car_painting_shader):
    // для автокраски нормал-мапа микро-зерна действует на базовый металлический слой (n),
    // а верхний прозрачный лак Clearcoat остаётся оптически гладким (ccN = geomN)!
    vec3 n = (uHasNormalTex > 0.5 && uQualityTier >= 1)
        ? applyNormalMap(geomN, vWorld, detUv)
        : geomN;
    vec3 ccN = (!isCarPaint && uHasNormalTex > 0.5 && uQualityTier >= 1)
        ? normalize(mix(geomN, n, 0.22))
        : geomN;

    // 4. Ambient Occlusion Map (glTF 2.0: R = AO, LINEAR) + затенение вблизи асфальта под порогами/арками/шинами
    float ao = 1.0;
    if (uHasOcclusionTex > 0.5) {
        float aoSample = texture(uOcclusionTex, vUv).r;
        ao = clamp(1.0 + uOcclusionStrength * (aoSample - 1.0), 0.14, 1.0);
    }
    float heightAboveRoad = max(vLocalPos.y + uBodyToWorld[3].y - uCarGroundY, 0.0);
    float groundProxAo = isVehicle
        ? mix(0.42, 1.0, smoothstep(0.02, 0.44, heightAboveRoad))
        : 1.0;
    // Для резины шин — дополнительное естественное затемнение нижней части, контактирующей с мокрым асфальтом
    if (isVehicle && uMatClass == 3) {
        groundProxAo *= mix(0.62, 1.0, smoothstep(0.01, 0.22, heightAboveRoad));
    }
    // Ниша арки затеняет шину и внутреннюю часть колеса. Наружная кромка
    // остаётся на свету при изменении вылета. Координаты заданы в метрах.
    float cavity = 1.0;
    if (isVehicle && uQualityTier >= 1 && heightAboveRoad < 1.0) {
        vec4 axle = vLocalPos.z > 0.0 ? uFrontArch : uRearArch;
        vec2 hub = (vLocalPos.yz - axle.yz) / max(axle.w, 0.12);
        float nearWheel = 1.0 - smoothstep(0.82, 1.64, dot(hub, hub));
        float inset = abs(vLocalPos.x) - axle.x;
        float inside = smoothstep(-0.38, -0.16, inset) * (1.0 - smoothstep(0.02, 0.16, inset));
        float overhang = smoothstep(-0.42, 0.82, hub.x);
        cavity -= nearWheel * inside * (0.13 + 0.45 * overhang);
    }
    float totalAo = ao * groundProxAo * cavity;

    // 5. Геометрический Specular Anti-Aliasing (Toksvig/Kaplanyan): сглаживает рёбра панелей без замыливания плоскостей
    vec3 dndu = dFdx(geomN);
    vec3 dndv = dFdy(geomN);
    float geomVar = clamp(max(dot(dndu, dndu), dot(dndv, dndv)) * 0.14, 0.0, 0.065);

    // 6. Clearcoat (KHR_materials_clearcoat) + тонкая фактура лака на ULTRA
    float cc = clamp(uClearcoat, 0.0, 1.0);
    float ccRough = uClearcoatRoughness;
    if (uHasClearcoatRoughTex > 0.5 && uQualityTier >= 2) {
        float ccMap = texture(uClearcoatRoughTex, vUv * uClearcoatUvScale).g;
        ccRough = mix(ccRough * 0.55, ccRough * 1.02, ccMap);
    }
    float microVar = 0.0;
    if (isCarPaint && uQualityTier >= 2 && uHasNormalTex > 0.5) {
        vec3 nx = dFdx(n - geomN);
        vec3 ny = dFdy(n - geomN);
        microVar = min(0.028, 0.18 * (dot(nx, nx) + dot(ny, ny)));
    }
    float effRough = sqrt(clamp(rough * rough + geomVar * 0.52 + microVar, 0.0014, 0.96));
    float effCcRough = sqrt(clamp(ccRough * ccRough + geomVar * 0.32, 0.0008, 0.80));
    float metalFlake = isCarPaint ? smoothstep(0.40, 0.90, metallic) : 0.0;
    // Чешуйки дают более широкое окрашенное отражение под тонким бесцветным лаком.
    effRough = min(0.99, effRough + 0.055 * metalFlake);
    float alphaRough = max(effRough * effRough, 0.0024);
    float ccAlpha = max(effCcRough * effCcRough, 0.0010);

    float ndv = clamp(dot(n, viewDir), 0.001, 1.0);
    float ccNdv = clamp(dot(ccN, viewDir), 0.001, 1.0);

    // Слой 1 (Пигмент и глубина лака): преломление Снеллиуса (IOR=1.5) + поглощение Beer-Lambert + металлик-флоп
    // Чистый насыщенный цвет металлической базы (как в car_painting_shader) без выбеливания и пластика!
    vec3 paintAlbedo = albedo;
    if (isCarPaint) {
        float cosIn = sqrt(max(0.05, 1.0 - (1.0 - ccNdv * ccNdv) * 0.4444));
        float opticalDepth = clamp((1.0 / cosIn) - 1.0, 0.0, 1.2);
        vec3 beerDeep = pow(max(albedo, vec3(0.001)), vec3(1.0 + 0.48 * opticalDepth));
        float flop = metallic * (1.0 - rough);
        float pigment = mix(0.98, mix(0.51, 1.23, ndv), flop);
        paintAlbedo = min(beerDeep * pigment, vec3(1.0));
    }

    // Физический F0: для тёмного/чёрного автометаллика учитываем реальный графитово-серебристый отблеск микро-хлопьев,
    // чтобы чёрный лак сверкал глубокими отражениями, а не проваливался в тусклый пластик!
    float dielecF0 = isRubber ? 0.022 : (isTrimPlastic ? 0.036 : 0.040);
    // Не подмешиваем синий канал к насыщенным красным и бронзовым краскам.
    float pigmentPeak = max(paintAlbedo.r, max(paintAlbedo.g, paintAlbedo.b));
    float darkFlake = 1.0 - smoothstep(0.015, 0.16, pigmentPeak);
    vec3 paintMetalF0 = mix(paintAlbedo, max(paintAlbedo, vec3(0.034, 0.036, 0.039)), darkFlake);
    vec3 F0 = isCarPaint
        ? mix(vec3(0.040), paintMetalF0, metallic)
        : mix(vec3(dielecF0), paintAlbedo, metallic);
    // Multi-scattering компенсация (Turquin): сохраняет яркость и чистоту высокого металлика (~0.96, rough ~0.247)
    vec3 multiScatter = vec3(1.0) + F0 * (isCarPaint ? (0.42 * effRough) : (0.30 * effRough));

    float fp1 = 1.0 - ccNdv;
    float fp2 = fp1 * fp1;
    float fresPow = fp2 * fp2 * fp1;
    // Глубокий керамический полиуретановый Clearcoat (IOR=1.56): 5% в лоб -> ~94% на скользящих гранях крыльев
    float ccF0 = isCarPaint ? 0.050 : 0.040;
    float ccFresEnv = (ccF0 + (0.91 - effCcRough * 0.52) * fresPow) * cc;
    // Стекло уже отражает свет на внешней границе. Ограничиваем второе отражение.
    if (isGlass) ccFresEnv *= 0.73;
    float fCcOut = (0.04 + 0.96 * fresPow) * cc;
    vec3 envFresnel = fresnelSchlickRoughness(ndv, F0, effRough);
    if (isGlass) envFresnel *= 0.68;
    // Lagarde specular occlusion: гасит ложные отражения в глубоких зазорах, арках и под днищем
    float specOcc = clamp(pow(ndv + totalAo, exp2(-16.0 * effRough - 1.0)) - 1.0 + totalAo, 0.12, 1.0);

    // 7. Непрямое ночное освещение + предфильтрованная GGX-кубмапа Токио/Shutoku (IBL)
    float openSky = 1.0 - uTunnelFactor * 0.68;
    float hemi = 0.5 + 0.5 * n.y;
    float carShadow = calcModelShadow(vWorld, geomN, isVehicle);
    vec3 skyFill = mix(vec3(0.027, 0.033, 0.054), vec3(0.032, 0.051, 0.074), uIsTouge);
    vec3 amb = mix(vec3(0.011, 0.012, 0.016), skyFill, hemi) * openSky;
    amb *= mix(isVehicle ? 0.34 : 0.42, 1.0, carShadow);
    amb += vec3(0.027, 0.020, 0.013) * uTunnelFactor;

    if (studio) {
        // Высокий нейтральный ключ, боковая заливка для дисков и тёплый контур сзади.
        vec3 bodyN = n * mat3(uBodyToWorld);
        float key = max(dot(bodyN, vec3(0.45, 0.82, 0.35)), 0.0);
        float rim = max(dot(bodyN, vec3(-0.44, 0.38, -0.81)), 0.0);
        float sideFill = abs(bodyN.x) * (1.0 - smoothstep(0.64, 1.46, heightAboveRoad));
        amb = amb * 0.45 + vec3(0.076, 0.082, 0.093) * (0.48 + 0.52 * hemi)
            + vec3(0.33, 0.34, 0.35) * key * (0.60 + 0.40 * carShadow)
            + vec3(0.19, 0.148, 0.108) * rim + vec3(0.19, 0.198, 0.21) * sideFill;
    }

    // Свет проходит через лак на входе и при выходе из пигментного слоя.
    float ccTrans = (1.0 - ccFresEnv) * (1.0 - 0.04 * cc);
    float glassDiffCut = isGlass ? 0.12 : 1.0;
    vec3 kDEnv = (vec3(1.0) - envFresnel) * (1.0 - metallic) * ccTrans * glassDiffCut;
    vec3 diffTotal = kDEnv * paintAlbedo * amb * totalAo;
    if (isCarPaint) {
        // Тонкая подложка пигмента в глубокой тени, чтобы высокий metallic=0.96 не проваливался в чёрный в тоннелях
        diffTotal += paintAlbedo * amb * totalAo * ccTrans * metallic * (studio ? 0.26 : 0.135);
    }
    vec3 specTotal = vec3(0.0);

    // Слой 2 (Отражения металлической базы с реальным микро-зерном normal/roughness из car_painting_shader)
    vec3 refl = reflect(-viewDir, n);
    vec3 envCol = sampleCarEnv(refl, vWorld, effRough, uTunnelFactor);
    float envBaseGain = isBareMetal ? 1.02 : (isCarPaint ? 1.04 : (isRubber ? 0.22 : (isTrimPlastic ? 0.36 : 0.56)));
    if (isVehicle) {
        float roughLoss = 1.0 - 0.42 * effRough * effRough;
        envBaseGain *= roughLoss * mix(0.72, 1.0, cavity);
        if (studio && !isRubber) {
            envCol += amb * (0.46 * metallic);
            if (isCarPaint) {
                float flank = 1.0 - abs(dot(n, uBodyToWorld[1].xyz));
                envCol *= 1.0 - metalFlake * 0.29 * flank;
            }
        }
    }
    float reflHorizonOcc = isVehicle ? mix(0.54, 1.0, smoothstep(-0.42, 0.06, refl.y)) : 1.0;
    specTotal += envCol * envFresnel * multiScatter * specOcc * reflHorizonOcc * ccTrans * envBaseGain;

    vec3 ccRefl = reflect(-viewDir, ccN);
    // Слой 3 (Независимый кристально-гладкий верхний слой лака Clearcoat по геометрической нормали ccN!)
    if (cc > 0.03) {
        vec3 ccEnv = sampleCarEnv(ccRefl, vWorld, effCcRough, uTunnelFactor);
        if (isCarPaint && uQualityTier >= 3 && !studio) {
            vec3 ccEnvGlow = sampleCarEnv(ccRefl, vWorld, clamp(effCcRough * 3.2, 0.12, 0.28), uTunnelFactor);
            ccEnv = mix(ccEnv, ccEnvGlow, 0.09);
        }
        float ccHorOcc = isVehicle ? mix(0.58, 1.0, smoothstep(-0.36, 0.06, ccRefl.y)) : 1.0;
        float ccGain = (uQualityTier >= 3) ? 1.22 : ((uQualityTier == 2) ? 1.06 : ((uQualityTier == 1) ? 0.86 : 0.62));
        if (studio) ccGain *= 1.02 - 0.19 * metalFlake;
        if (isGlass) ccGain *= 0.94;
        specTotal += ccEnv * ccFresEnv * ccGain * ccHorOcc * mix(0.48, 1.0, totalAo);
    }

    // Матовая бархатистость резины шин на скользящих углах
    if (isRubber) {
        float rubberSheen = pow(1.0 - ndv, 3.2) * 0.026 * openSky * totalAo;
        diffTotal += vec3(0.09, 0.095, 0.105) * rubberSheen;
    }

    // Физический отблеск металлической крошки из реальных карт car_painting_shader (normal tilt + roughness micro-dip, 0 алиасинга!)
    float flake = 0.0;
    if (isCarPaint && uQualityTier >= 1) {
        float nTilt = clamp(length(n - geomN) * 38.0, 0.0, 1.0);
        float rDip = (1.0 - smoothstep(0.175, 0.245, rough));
        float resolved = 1.0 - smoothstep(0.003, 0.024, microVar);
        flake = metallic * resolved * (nTilt * 0.55 + rDip * 0.45)
            * ((uQualityTier >= 3) ? 0.55 : ((uQualityTier == 2) ? 0.42 : 0.28));
        if (studio) specTotal += envCol * F0 * (flake * 0.34 * totalAo);
    }

    // 8. Направленный свет ночного неба/города (с чёткими тенями от спойлера, зеркал и арок)
    vec3 moonRad = vec3(0.66, 0.80, 1.0) * (0.18 * openSky * carShadow);
    evalPbrLight(SUN_DIR * 60.0, 60.0, 0.0, moonRad, n, ccN, viewDir, ndv, refl, ccRefl, fCcOut, paintAlbedo, F0, multiScatter, metallic, effRough, alphaRough, cc, ccAlpha, isCarPaint || isGlass, 0.0, diffTotal, specTotal);

    // 9. Уличные фонари: Karis Representative-Point отражение реальных плафонов (~0.72м) на капоте, крыше и дверях!
    float lampAo = mix(0.65, 1.0, groundProxAo) * cavity * (studio ? 0.32 : 1.0);
    float neonAo = mix(0.70, 1.0, groundProxAo) * cavity * (studio ? 0.14 : 1.0);
    // В гараже основную работу выполняют панели, оставляем только ближайшие акценты.
    int lampBudget = studio ? min(uLampCount, 2) : uLampCount;
    int neonBudget = studio ? min(uNeonCount, 1) : uNeonCount;
    for (int i = 0; i < 8; i++) {
        if (i >= lampBudget) break;
        vec3 toL = uLamps[i] - vWorld;
        float d2 = dot(toL, toL);
        if (d2 >= 2704.0) continue;
        float lDist = sqrt(max(d2, 0.01));
        float radialFade = (1.0 - smoothstep(10.0, 52.0, lDist));
        vec3 lDir = toL / lDist;
        float downCone = mix(smoothstep(-0.08, 0.42, lDir.y), 1.0, uTunnelFactor * 0.85);
        float att = (radialFade * downCone) / (1.0 + d2 * 0.0135);
        float lampSelfShadow = isVehicle ? mix(mix(0.64, 1.0, carShadow), 1.0, (1.0 - smoothstep(0.15, 0.65, lDir.y))) : 1.0;
        vec3 radiance = uLampCols[i] * (att * 1.54 * lampSelfShadow * lampAo);
        bool doCc = (uQualityTier >= 2) || (uQualityTier == 1 && (i < 4 || isCarPaint));
        evalPbrLight(toL, lDist, 0.72, radiance, n, ccN, viewDir, ndv, refl, ccRefl, fCcOut, paintAlbedo, F0, multiScatter, metallic, effRough, alphaRough, cc, ccAlpha, doCc, flake, diffTotal, specTotal);
    }

    // 10. Неоновые вывески и витрины: Karis Representative-Point отражение реальных вывесок (~1.05м) на бортах и крыльях!
    for (int i = 0; i < 6; i++) {
        if (i >= neonBudget) break;
        vec3 toN = uNeonPos[i] - vWorld;
        float d2 = dot(toN, toN);
        if (d2 >= 1156.0) continue;
        float nDist = sqrt(max(d2, 0.01));
        float radialFade = (1.0 - smoothstep(8.0, 34.0, nDist));
        float att = radialFade / (1.0 + d2 * 0.018);
        vec3 radiance = uNeonCol[i] * (att * 0.80 * neonAo);
        bool doCcNeon = (uQualityTier >= 2);
        evalPbrLight(toN, nDist, 1.05, radiance, n, ccN, viewDir, ndv, refl, ccRefl, fCcOut, paintAlbedo, F0, multiScatter, metallic, effRough, alphaRough, cc, ccAlpha, doCcNeon, flake * 0.6, diffTotal, specTotal);
    }

    // Соперники получают свет локальных фар, сохраняя автомобильные материалы и AO.
    if (uSubject == 0 || uSubject == 2) {
        float hRaw = lowBeam(vWorld, n, uHeadL, false, false)
                   + lowBeam(vWorld, n, uHeadR, false, false);
        float hSum = hRaw / (1.0 + hRaw * 0.25);
        diffTotal += (1.0 - metallic) * albedo * vec3(0.96, 0.985, 1.0) * hSum * 1.08;
    }
    if (isVehicle) {
        if (uSubject != 2 && uAlphaMode != 2) {
            vec3 toT = uTailPos - vWorld;
            float dt2 = dot(toT, toT);
            if (dt2 < 5.5) {
                float tAtt = 1.0 / (1.0 + dt2 * 2.4);
                vec3 tDir = toT * inversesqrt(max(dt2, 0.02));
                diffTotal += (1.0 - metallic) * albedo * vec3(1.0, 0.035, 0.015) * max(dot(n, tDir), 0.0) * tAtt * mix(0.12, 0.68, uBrake);
            }
        }
        // Выразительный естественный силуэтный отблеск ночного неба на гранях и расширителях кузова (не на резине!)
        if (!isRubber) {
            float rim = pow(1.0 - ccNdv, 4.2) * max(0.0, geomN.y * 0.62 + 0.38) * openSky * totalAo;
            specTotal += vec3(0.028, 0.040, 0.066) * rim * (0.24 + 0.86 * cc);
        }
    }

    // 12. Синий отсвет пламени выхлопа
    if (uFlameInt > 0.02 && uUnlitNightMix < 0.5) {
        vec3 toF = uFlamePos - vWorld;
        float df2 = dot(toF, toF);
        float fDist = sqrt(max(df2, 0.01));
        float fAtt = 1.0 / (1.0 + df2 * 0.85);
        vec3 fRad = vec3(0.18, 0.58, 1.0) * (fAtt * uFlameInt * 1.45);
        evalPbrLight(toF, fDist, 0.28, fRad, n, ccN, viewDir, ndv, refl, ccRefl, fCcOut, paintAlbedo, F0, multiScatter, metallic, effRough, alphaRough, cc, ccAlpha, uQualityTier >= 2, 0.0, diffTotal, specTotal);
    }

    // 13. Emissive Map (sRGB -> Linear) + многокамерная оптическая детализация фар и задних фонарей
    vec3 emissivePart = uEmissive;
    vec3 ledMask = (uHasEmissiveTex > 0.5) ? srgbToLinear(texture(uEmissiveTex, vUv).rgb) : vec3(1.0);
    emissivePart *= ledMask;
    vec3 dynEmissive = uEmissiveBoost;
    if (isOpticalLight) {
        // Если у оптики задана карта LED-маски (uEmissiveTex), динамический свет повторяет 3D-рисунок LED-ячеек и рёбер (0% плоского пятна!)
        dynEmissive *= ledMask;
        // Естественная направленность автомобильной оптики: рельеф рефлекторов (ndv) + объёмный фокус ядра
        float opticFocus = (uHasEmissiveTex > 0.5)
            ? (0.52 + 0.68 * pow(ndv, 1.35))
            : (0.86 + 0.34 * pow(ndv, 1.25));
        emissivePart *= opticFocus;
        dynEmissive *= opticFocus;
    }
    emissivePart += dynEmissive;

    vec3 col;
    if (uUnlitNightMix > 0.5) {
        vec3 rawLin = (uHasTex > 0.5) ? srgbToLinear(tex.rgb) : uBaseColor;
        float luma = dot(tex.rgb, vec3(0.299, 0.587, 0.114));
        float litMask = smoothstep(0.34, 0.80, luma);
        col = rawLin * vec3(0.04, 0.05, 0.07) + diffTotal * 0.90 + rawLin * litMask * 0.82 + specTotal * 0.28 + emissivePart;
    } else {
        // Мягкое сжатие экстремальных пиков блика: кузов и хром живые, без паразитного белого ореола Bloom
        float peak = max(specTotal.r, max(specTotal.g, specTotal.b));
        float over = max(peak - 0.92, 0.0);
        float compression = (0.92 + over / (1.0 + 0.72 * over)) / max(peak, 0.92);
        col = diffTotal + specTotal * compression + emissivePart;
    }

    col = nightAir(col, vWorld, uCam, -viewDir, length(vWorld - uCam), uIsTouge, uTunnelFactor, uTime, uQualityTier);
    if (uHdr < 0.5) col = nightDisplay(col, uExposure, uContrast) + nightDither(gl_FragCoord.xy);

    // Физический Френель прозрачности стекла: прозрачное под прямым углом (видно салон/фары), плотно отражает под острым
    float finalAlpha = 1.0;
    if (uAlphaMode == 2) {
        if (isGlass) {
            float glassF = 0.04 + 0.96 * fresPow;
            finalAlpha = min(alpha + glassF * (1.0 - alpha) * 0.85, max(alpha, 0.95));
        } else {
            finalAlpha = clamp(alpha + fresPow * 0.36, 0.22, 0.94);
        }
    }
    outColor = vec4(col, finalAlpha);
}
"""

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(s)
            GLES30.glDeleteShader(s)
            throw RuntimeException("Shader error: $log")
        }
        return s
    }

    private fun linkProgram(vSrc: String, fSrc: String): Int {
        val vs = compile(GLES30.GL_VERTEX_SHADER, vSrc)
        val fs = try {
            compile(GLES30.GL_FRAGMENT_SHADER, fSrc)
        } catch (t: Throwable) {
            GLES30.glDeleteShader(vs)
            throw t
        }
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        GLES30.glDetachShader(p, vs)
        GLES30.glDetachShader(p, fs)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(p)
            GLES30.glDeleteProgram(p)
            throw RuntimeException("Link error: $log")
        }
        return p
    }

    /**
     * Сценарий A (потеря EGL-контекста и создание нового):
     * Обнуляем все устаревшие OpenGL-идентификаторы и ссылки на объекты старого контекста
     * СТРОГО без вызовов glDelete*, чтобы не затронуть ресурсы нового контекста.
     * CPU-данные (кэш GLB-моделей в ModelLoaderRegistry, выбранный автомобиль, режим) сохраняются.
     */
    private fun resetAllGlHandlesForNewContext() {
        tunnelLight = Float.NaN
        skyVao = 0
        skyVbo = 0
        skyProg = 0
        worldProg = 0
        modelProg = 0

        cityTextures = null
        activeTexTier = -1
        activeShadowSize = -1
        cityWorld = null
        carAssembly = null
        for (i in assemblyPool.indices) assemblyPool[i] = null

        texManager.resetGlHandles()
        shadowMapper.resetGlHandles()
        postProcessor.resetGlHandles()
        driftEffects.resetGlHandles()
        sparksEffect.resetGlHandles()
        exhaustFlame.resetGlHandles()
        landmarkProps.resetGlHandles()
        tougeForest.resetGlHandles()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        glReady = false
        try {
        // 0. Сначала сбрасываем все GL-дескрипторы старого контекста без glDelete*
        resetAllGlHandlesForNewContext()

        GLES30.glClearColor(0.002f, 0.002f, 0.004f, 1f)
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
        skyTier = GLES30.glGetUniformLocation(skyProg, "uQualityTier")
        uSkyHdr = GLES30.glGetUniformLocation(skyProg, "uHdr")
        uSkyExposure = GLES30.glGetUniformLocation(skyProg, "uExposure")
        uSkyContrast = GLES30.glGetUniformLocation(skyProg, "uContrast")
        uSkyIsTouge = GLES30.glGetUniformLocation(skyProg, "uIsTouge")

        val skyIds = IntArray(1)
        GLES30.glGenVertexArrays(1, skyIds, 0)
        skyVao = skyIds[0]
        GLES30.glBindVertexArray(skyVao)
        val skyVb = IntArray(1)
        GLES30.glGenBuffers(1, skyVb, 0)
        skyVbo = skyVb[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skyVbo)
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
        wRoadNormal = GLES30.glGetUniformLocation(worldProg, "uRoadNormal")
        wRoadRough = GLES30.glGetUniformLocation(worldProg, "uRoadRough")
        wRoadWear = GLES30.glGetUniformLocation(worldProg, "uRoadWear")
        wSoil = GLES30.glGetUniformLocation(worldProg, "uSoil")
        wPassEnv = GLES30.glGetUniformLocation(worldProg, "uPassEnv")
        wRoadPortals = GLES30.glGetUniformLocation(worldProg, "uRoadPortals")
        wUseRoadPbr = GLES30.glGetUniformLocation(worldProg, "uUseRoadPbr")
        wWetEnabled = GLES30.glGetUniformLocation(worldProg, "uWetEnabled")
        wMicroDetail = GLES30.glGetUniformLocation(worldProg, "uMicroDetail")
        wQualityTier = GLES30.glGetUniformLocation(worldProg, "uQualityTier")
        wHdr = GLES30.glGetUniformLocation(worldProg, "uHdr")
        wExposure = GLES30.glGetUniformLocation(worldProg, "uExposure")
        wContrast = GLES30.glGetUniformLocation(worldProg, "uContrast")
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
        wHeadLeft = GLES30.glGetUniformLocation(worldProg, "uHeadLeft")
        wTailPos = GLES30.glGetUniformLocation(worldProg, "uTailPos")
        wTailHalf = GLES30.glGetUniformLocation(worldProg, "uTailHalf")
        wBrake = GLES30.glGetUniformLocation(worldProg, "uBrake")
        wReverse = GLES30.glGetUniformLocation(worldProg, "uReverse")
        wFlamePos = GLES30.glGetUniformLocation(worldProg, "uFlamePos")
        wFlameInt = GLES30.glGetUniformLocation(worldProg, "uFlameInt")
        wLightVP = GLES30.glGetUniformLocation(worldProg, "uLightVP")
        wShadowMap = GLES30.glGetUniformLocation(worldProg, "uShadowMap")
        wShadowEnabled = GLES30.glGetUniformLocation(worldProg, "uShadowEnabled")
        wShadowTexel = GLES30.glGetUniformLocation(worldProg, "uShadowTexel")
        wShadowPcfMode = GLES30.glGetUniformLocation(worldProg, "uShadowPcfMode")
        wIsTouge = GLES30.glGetUniformLocation(worldProg, "uIsTouge")
        // Привязываем постоянные слоты сэмплеров worldProg один раз при линковке
        GLES30.glUseProgram(worldProg)
        GLES30.glUniform1i(wAlbedo, 0)
        GLES30.glUniform1i(wAux, 1)
        GLES30.glUniform1i(wNormalDetail, 2)
        GLES30.glUniform1i(wShadowMap, 3)
        GLES30.glUniform1i(wRoadNormal, 4)
        GLES30.glUniform1i(wRoadRough, 5)
        GLES30.glUniform1i(wRoadWear, 6)
        GLES30.glUniform1i(wPassEnv, 7)
        GLES30.glUniform1i(wSoil, 8)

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
        mClearcoatRoughness = GLES30.glGetUniformLocation(modelProg, "uClearcoatRoughness")
        mEmissive = GLES30.glGetUniformLocation(modelProg, "uEmissive")
        mEmissiveBoost = GLES30.glGetUniformLocation(modelProg, "uEmissiveBoost")
        mUnlitNightMix = GLES30.glGetUniformLocation(modelProg, "uUnlitNightMix")
        mMetalRoughTex = GLES30.glGetUniformLocation(modelProg, "uMetalRoughTex")
        mHasMetalRoughTex = GLES30.glGetUniformLocation(modelProg, "uHasMetalRoughTex")
        mNormalTex = GLES30.glGetUniformLocation(modelProg, "uNormalTex")
        mHasNormalTex = GLES30.glGetUniformLocation(modelProg, "uHasNormalTex")
        mNormalScale = GLES30.glGetUniformLocation(modelProg, "uNormalScale")
        mOcclusionTex = GLES30.glGetUniformLocation(modelProg, "uOcclusionTex")
        mHasOcclusionTex = GLES30.glGetUniformLocation(modelProg, "uHasOcclusionTex")
        mOcclusionStrength = GLES30.glGetUniformLocation(modelProg, "uOcclusionStrength")
        mEmissiveTex = GLES30.glGetUniformLocation(modelProg, "uEmissiveTex")
        mHasEmissiveTex = GLES30.glGetUniformLocation(modelProg, "uHasEmissiveTex")
        mClearcoatRoughTex = GLES30.glGetUniformLocation(modelProg, "uClearcoatRoughTex")
        mHasClearcoatRoughTex = GLES30.glGetUniformLocation(modelProg, "uHasClearcoatRoughTex")
        mClearcoatUvScale = GLES30.glGetUniformLocation(modelProg, "uClearcoatUvScale")
        mDetailUvScale = GLES30.glGetUniformLocation(modelProg, "uDetailUvScale")
        mIsCarPaint = GLES30.glGetUniformLocation(modelProg, "uIsCarPaint")
        mMatClass = GLES30.glGetUniformLocation(modelProg, "uMatClass")
        mFpvGlass = GLES30.glGetUniformLocation(modelProg, "uFpvGlass")
        mIsTouge = GLES30.glGetUniformLocation(modelProg, "uIsTouge")
        mEnvCube = GLES30.glGetUniformLocation(modelProg, "uEnvCube")
        mEnvMaxMip = GLES30.glGetUniformLocation(modelProg, "uEnvMaxMip")
        mEnvRot = GLES30.glGetUniformLocation(modelProg, "uEnvRot")
        mCarGroundY = GLES30.glGetUniformLocation(modelProg, "uCarGroundY")
        mFlamePos = GLES30.glGetUniformLocation(modelProg, "uFlamePos")
        mFlameInt = GLES30.glGetUniformLocation(modelProg, "uFlameInt")
        mHeadL = GLES30.glGetUniformLocation(modelProg, "uHeadL")
        mHeadR = GLES30.glGetUniformLocation(modelProg, "uHeadR")
        mHeadDir = GLES30.glGetUniformLocation(modelProg, "uHeadDir")
        mHeadLeft = GLES30.glGetUniformLocation(modelProg, "uHeadLeft")
        mSubject = GLES30.glGetUniformLocation(modelProg, "uSubject")
        mBodyToWorld = GLES30.glGetUniformLocation(modelProg, "uBodyToWorld")
        mFrontArch = GLES30.glGetUniformLocation(modelProg, "uFrontArch")
        mRearArch = GLES30.glGetUniformLocation(modelProg, "uRearArch")
        mTailPos = GLES30.glGetUniformLocation(modelProg, "uTailPos")
        mBrake = GLES30.glGetUniformLocation(modelProg, "uBrake")
        mLightVP = GLES30.glGetUniformLocation(modelProg, "uLightVP")
        mShadowMap = GLES30.glGetUniformLocation(modelProg, "uShadowMap")
        mShadowEnabled = GLES30.glGetUniformLocation(modelProg, "uShadowEnabled")
        mShadowTexel = GLES30.glGetUniformLocation(modelProg, "uShadowTexel")
        mShadowPcfMode = GLES30.glGetUniformLocation(modelProg, "uShadowPcfMode")
        mHdr = GLES30.glGetUniformLocation(modelProg, "uHdr")
        mExposure = GLES30.glGetUniformLocation(modelProg, "uExposure")
        mTime = GLES30.glGetUniformLocation(modelProg, "uTime")
        mContrast = GLES30.glGetUniformLocation(modelProg, "uContrast")
        // Привязываем постоянные слоты сэмплеров modelProg один раз при линковке
        GLES30.glUseProgram(modelProg)
        GLES30.glUniform1i(mTex, 0)
        GLES30.glUniform1i(mMetalRoughTex, 1)
        GLES30.glUniform1i(mNormalTex, 2)
        GLES30.glUniform1i(mShadowMap, 3)
        GLES30.glUniform1i(mOcclusionTex, 4)
        GLES30.glUniform1i(mEmissiveTex, 5)
        GLES30.glUniform1i(mClearcoatRoughTex, 6)
        GLES30.glUniform1i(mEnvCube, 7)
        GLES30.glUniform1f(mFpvGlass, 0f)

        shadowMapper.init(::linkProgram)
        postProcessor.init(::linkProgram)
        driftEffects.init(::linkProgram)
        sparksEffect.init(::linkProgram)
        exhaustFlame.init(::linkProgram)
        tougeForest.init(::linkProgram)

        texManager.init()
        val initQ = GraphicsSettings.quality
        cityTextures = CityTextures(context.assets, texManager, initQ.texResolutionTier, initQ.shadowTexSize)
        activeTexTier = initQ.texResolutionTier
        activeShadowSize = initQ.shadowTexSize

        shadowMapper.ensureSize(initQ.shadowMapSize)
        if (usesSceneTarget(initQ) && surfaceW > 1 && surfaceH > 1) {
            postProcessor.resize(
                surfaceW, surfaceH,
                needBloom = initQ.bloomEnabled,
                halfResBloom = initQ.bloomHalfRes,
                bloomLevels = initQ.bloomPasses,
                maxShortSide = renderCapFor(initQ),
                ldrOnly = !initQ.postProcessEnabled
            )
        }

        // В новом контексте cityWorld уже обнулён без glDelete* — создаём активную карту (Город или Горный Touge)
        synchronized(trackCopyLock) {
            track.loadMap(selectedMap)
        }
        hudTrackVersion++
        cityWorld = if (selectedMap == MapId.TOUGE_PASS) TougeBuilder.build(track) else CityBuilder.build(track)
        if (selectedMap == MapId.TOUGE_PASS) {
            tougeForest.ensureLoaded(context.assets, texManager, track, initQ.texResolutionTier)
        }

        // В новом контексте carAssembly уже обнулён без glDelete* — пересоздаём меши и загружаем все текстуры из CPU-кэша GLB
        loadSelectedCar(selectedCar, releaseOldGlResources = false)
        if (gameMode == GameMode.GARAGE) {
            orbitalCamera.enterGarage(car.h)
        } else {
            orbitalCamera.resetToDriving(car.h)
        }

        pendingLandmarkLoad = true
        frameCounter = 0
        lightsCacheDirty = true
        shadowCacheDirty = true
        glReady = true

        sound.initAssets(context.assets)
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
        val q = GraphicsSettings.quality
        if (usesSceneTarget(q)) {
            postProcessor.resize(
                surfaceW, surfaceH,
                needBloom = q.bloomEnabled,
                halfResBloom = q.bloomHalfRes,
                bloomLevels = q.bloomPasses,
                maxShortSide = renderCapFor(q),
                ldrOnly = !q.postProcessEnabled
            )
        } else {
            postProcessor.releaseTargets()
        }
    }

    // На LOW нужен только недорогой LDR-апскейл, если экран выше лимита.
    private fun usesSceneTarget(q: QualityLevel): Boolean =
        q.postProcessEnabled || min(surfaceW, surfaceH) > renderCapFor(q)

    private fun renderCapFor(q: QualityLevel): Int = when (q) {
        QualityLevel.LOW -> 720
        QualityLevel.MEDIUM -> 768
        QualityLevel.HIGH -> 864
        QualityLevel.ULTRA -> 1000
    }

    private fun fmt(t: Float): String {
        val m = (t / 60f).toInt()
        val s = t - m * 60f
        return String.format(Locale.US, "%d:%04.1f", m, s)
    }

    // Фиксированные слоты. При смене соседей старый свет гаснет на своём месте,
    // затем новый загорается в своей точке. Первые слоты остаются ближайшими.
    private class LightSet(
        capacity: Int, private val pos: FloatArray, private val col: FloatArray
    ) {
        var size = 0
            private set
        private val target = arrayOfNulls<WorldPointLight>(capacity)
        private val live = arrayOfNulls<WorldPointLight>(capacity)
        private val gain = FloatArray(capacity)

        fun select(source: List<WorldPointLight>, indices: IntArray, count: Int, reset: Boolean) {
            if (reset || count != size || count == 0) {
                size = count
                pos.fill(0f)
                col.fill(0f)
                target.fill(null)
                live.fill(null)
                for (k in 0 until size) {
                    target[k] = source[indices[k]]
                    live[k] = target[k]
                    gain[k] = 1f
                }
                return
            }
            for (k in 0 until size) target[k] = source[indices[k]]
            // Сначала сохраняем яркости всех совпавших источников независимо от их ранга.
            for (k in 0 until size) {
                if (live[k] === target[k]) continue
                for (j in 0 until size) {
                    if (live[j] !== target[k]) continue
                    val old = live[k]
                    live[k] = live[j]
                    live[j] = old
                    val g = gain[k]
                    gain[k] = gain[j]
                    gain[j] = g
                    break
                }
            }
        }

        fun update(dt: Float) {
            val step = dt * 12f
            for (k in 0 until size) {
                if (live[k] !== target[k]) {
                    gain[k] -= step
                    if (gain[k] <= 0f) {
                        live[k] = target[k]
                        gain[k] = -gain[k]
                    }
                } else {
                    gain[k] = min(1f, gain[k] + step)
                }
                val l = live[k] ?: continue
                val t = gain[k]
                val intensity = t * t * (3f - 2f * t)
                val i = k * 3
                pos[i] = l.x
                pos[i + 1] = l.y
                pos[i + 2] = l.z
                col[i] = l.r * intensity
                col[i + 1] = l.g * intensity
                col[i + 2] = l.b * intensity
            }
        }
    }

    private fun selectNearestLights(
        source: List<WorldPointLight>,
        limit: Int,
        lights: LightSet
    ) {
        val count = min(limit, source.size)
        if (count == 0) {
            lights.select(source, pickIdx, 0, true)
            return
        }
        for (k in 0 until count) {
            pickIdx[k] = -1
            pickDist[k] = Float.MAX_VALUE
        }
        val cfx = sin(car.h); val cfz = cos(car.h)
        val ahead = if (orbitalCamera.isDrivingMode) 14.0f else 2.0f
        val px = car.x + cfx * ahead
        val pz = car.z + cfz * ahead
        for (i in 0 until source.size) {
            val l = source[i]
            val dx = l.x - px; val dz = l.z - pz
            val dy = l.y - car.y - 2f
            val d2 = dx * dx + dz * dz + dy * dy * 0.65f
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
        lights.select(source, pickIdx, count, lightsCacheDirty)
    }

    private fun updateNearestLights(quality: QualityLevel, dt: Float) {
        val world = cityWorld ?: return
        val drv = orbitalCamera.isDrivingMode
        val dx = car.x - lastLightX
        val dz = car.z - lastLightZ
        val dyaw = abs(atan2(sin(car.h - lastLightYaw), cos(car.h - lastLightYaw)))
        if (lightsCacheDirty || lastLightLamps != quality.activeLamps ||
            lastLightNeons != quality.activeNeons || lastLightDriving != drv ||
            dx * dx + dz * dz >= 0.56f || dyaw >= 0.06f
        ) {
            lastLightX = car.x
            lastLightZ = car.z
            lastLightYaw = car.h
            lastLightDriving = drv
            lastLightLamps = quality.activeLamps
            lastLightNeons = quality.activeNeons
            selectNearestLights(world.streetLamps, quality.activeLamps, lampSet)
            selectNearestLights(world.neonLights, quality.activeNeons, neonSet)
            lightsCacheDirty = false
        }
        lampSet.update(dt)
        neonSet.update(dt)
    }

    private fun bindWorldMaterial(matType: WorldMaterialType, ct: CityTextures) {
        GLES30.glUniform1i(wMatType, matType.id)
        val albTex: Int
        val auxTex: Int
        when (matType) {
            WorldMaterialType.ROAD -> { albTex = ct.roadAlbedo; auxTex = ct.roadWetMacro }
            WorldMaterialType.CONCRETE -> { albTex = ct.concreteAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.BARRIER_CONCRETE -> { albTex = if (selectedMap == MapId.TOUGE_PASS) ct.concreteAlbedo else ct.barrierConcreteAlbedo; auxTex = ct.roadWetMacro }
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
            WorldMaterialType.SIDEWALK -> { albTex = if (selectedMap == MapId.TOUGE_PASS) ct.tougeVerge else ct.sidewalkAlbedo; auxTex = ct.roadWetMacro }
            WorldMaterialType.PROP_ATLAS -> { albTex = ct.streetPropAtlas; auxTex = texManager.blackTexId }
            WorldMaterialType.FOLIAGE -> { albTex = ct.foliageAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.ROAD_HARDWARE -> { albTex = texManager.whiteTexId; auxTex = ct.roadWetMacro }
            WorldMaterialType.ROAD_MARKING -> { albTex = ct.roadMarkingAlbedo; auxTex = ct.roadWetMacro }
            WorldMaterialType.MOUNTAIN_ROCK -> { albTex = ct.mountainRockAlbedo; auxTex = ct.mountainRockNormal }
            else -> { albTex = texManager.whiteTexId; auxTex = texManager.blackTexId }
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, albTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, auxTex)
    }

    // Выполняется один раз до отрисовки локальной машины и подмены сборок в LAN.
    // Матрица шасси уже содержит посадку, тангаж и крен.
    private fun updateLightPose(assembly: CarAssembly?) {
        val spec = if (assembly != null) CarCatalog.byId(assembly.carId) else selectedCar
        val m = assembly?.chassisGroup?.worldMatrix
        tailHalf = spec.taillightHalfX
        if (m == null) {
            // При ошибке загрузки GLB оставляем освещение дороги доступным.
            val x = sin(car.h)
            val z = cos(car.h)
            beamForward[0] = x
            beamForward[1] = 0f
            beamForward[2] = z
            beamLeft[0] = z
            beamLeft[1] = 0f
            beamLeft[2] = -x
        }
        for (i in 0..2) {
            if (m != null) {
                beamForward[i] = m[8 + i]
                beamLeft[i] = m[i]
            }
            val up = if (m != null) m[4 + i] else if (i == 1) 1f else 0f
            val pos = if (m != null) m[12 + i] else when (i) {
                0 -> car.x
                1 -> car.y + tmpPaintCfg.stance.rideHeightM
                else -> car.z
            }
            val front = pos + up * spec.headlightY + beamForward[i] * spec.headlightZ
            val dx = beamLeft[i] * spec.headlightHalfX
            beamL[i] = front + dx
            beamR[i] = front - dx
            tailCenter[i] = pos + up * spec.taillightY + beamForward[i] * spec.taillightZ
        }
    }

    private fun drawWorld(
        world: CityWorld,
        ct: CityTextures,
        quality: QualityLevel,
        sceneHdr: Boolean,
        tunnelFac: Float,
        ex: Float, ey: Float, ez: Float,
        elapsed: Float
    ) {
        GLES30.glUseProgram(worldProg)
        GLES30.glUniformMatrix4fv(wVP, 1, false, vp, 0)
        GLES30.glUniform3f(wCam, ex, ey, ez)
        GLES30.glUniform1f(wTime, elapsed)
        // Слоты сэмплеров 0..5 уже привязаны один раз при линковке worldProg
        GLES30.glUniform1f(wUseRoadPbr, if (ct.hasRoadPbrTextures) 1f else 0f)
        GLES30.glUniform1f(wWetEnabled, if (quality.wetReflections) 1f else 0f)
        GLES30.glUniform1f(wMicroDetail, if (quality.microSurfaceDetail) 1f else 0f)
        GLES30.glUniform1i(wQualityTier, quality.tierIndex)
        GLES30.glUniform1f(wHdr, if (sceneHdr) 1f else 0f)
        GLES30.glUniform3fv(wExposure, 1, frameExposure, 0)
        GLES30.glUniform1f(wContrast, quality.contrast)
        GLES30.glUniform1f(wTunnelFactor, tunnelFac)
        GLES30.glUniform1i(wLampCount, lampSet.size)
        GLES30.glUniform1i(wNeonCount, neonSet.size)
        GLES30.glUniform3fv(wLamps, 8, lampPosBuf, 0)
        GLES30.glUniform3fv(wLampCols, 8, lampColBuf, 0)
        GLES30.glUniform3fv(wNeonPos, 6, neonPosBuf, 0)
        GLES30.glUniform3fv(wNeonCol, 6, neonColBuf, 0)

        // Привязываем микрорельеф бетона (слот 2) и реальные PBR-карты мокрого асфальта (слоты 4 и 5)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ct.roadNormalDetail)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ct.roadPbrNormal)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ct.roadPbrRough)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE6)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ct.roadWear)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE7)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, if (ct.tougeEnvCube != 0) ct.tougeEnvCube else texManager.fallbackCubeTexId)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE8)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ct.passSoil)
        GLES30.glUniform4fv(wRoadPortals, 1, world.roadPortals, 0)

        GLES30.glUniform3fv(wHeadL, 1, beamL, 0)
        GLES30.glUniform3fv(wHeadR, 1, beamR, 0)
        GLES30.glUniform3fv(wHeadDir, 1, beamForward, 0)
        GLES30.glUniform3fv(wHeadLeft, 1, beamLeft, 0)
        GLES30.glUniform3fv(wTailPos, 1, tailCenter, 0)
        GLES30.glUniform1f(wTailHalf, tailHalf)
        GLES30.glUniform1f(wBrake, if (car.isBraking) 1f else 0f)
        GLES30.glUniform1f(wReverse, if (car.isReversing) 1f else 0f)
        GLES30.glUniform3f(wFlamePos, exhaustFlame.worldTipX, exhaustFlame.worldTipY, exhaustFlame.worldTipZ)
        GLES30.glUniform1f(wFlameInt, exhaustFlame.flameIntensity)
        GLES30.glUniformMatrix4fv(wLightVP, 1, false, shadowMapper.lightVP, 0)
        GLES30.glUniform1f(wShadowEnabled, if (shadowMapper.ready) 1f else 0f)
        GLES30.glUniform2f(wShadowTexel, shadowMapper.texelUv, shadowMapper.texelMeters)
        GLES30.glUniform1i(wShadowPcfMode, quality.shadowPcfMode)
        GLES30.glUniform1f(wIsTouge, if (selectedMap == MapId.TOUGE_PASS) 1f else 0f)
        val shTex = shadowMapper.bindTexId
        if (shTex != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shTex)
        }

        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)

        bindWorldMaterial(if (selectedMap == MapId.TOUGE_PASS) WorldMaterialType.MOUNTAIN_ROCK else WorldMaterialType.CONCRETE, ct)
        world.groundMesh.draw()

        var lastMatId = -1
        val maxLod = quality.maxLodTier
        val detailDistSq = quality.detailDrawDist * quality.detailDrawDist
        val hardwareDist = 96f + 28f * quality.tierIndex
        val hardwareDistSq = hardwareDist * hardwareDist
        for (ci in 0 until world.chunks.size) {
            val chunk = world.chunks[ci]
            if (!frustum.isAabbVisible(chunk.aabb)) continue
            val batches = chunk.batches
            for (bi in 0 until batches.size) {
                val b = batches[bi]
                if (b.lodTier > maxLod) continue
                val hardware = b.materialType == WorldMaterialType.ROAD_HARDWARE
                if (hardware || (b.lodTier == maxLod && maxLod > 0 && detailDistSq > 0f)) {
                    val cx = ex.coerceIn(b.aabb.minX, b.aabb.maxX)
                    val cz = ez.coerceIn(b.aabb.minZ, b.aabb.maxZ)
                    val dx = cx - ex
                    val dz = cz - ez
                    val limitSq = if (hardware) hardwareDistSq else detailDistSq
                    if (dx * dx + dz * dz > limitSq) continue
                }
                if (!frustum.isAabbVisible(b.aabb)) continue
                if (b.materialType.id != lastMatId) {
                    bindWorldMaterial(b.materialType, ct)
                    if (b.materialType == WorldMaterialType.ROAD_MARKING || b.materialType == WorldMaterialType.ROAD_HARDWARE) {
                        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
                        GLES30.glPolygonOffset(-2.0f, -2.0f)
                    } else {
                        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
                    }
                    lastMatId = b.materialType.id
                }
                b.mesh.draw()
            }
        }
        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    // Плавный поворот городской IBL между соседними сегментами.
    // Для перевала азимут хребтов и заката зафиксирован в мировых координатах.
    private fun bindRoadAxis(x: Float, z: Float, i: Int) {
        val j = if (i + 1 < track.n) i + 1 else 0
        val dx = track.cx[j] - track.cx[i]
        val dz = track.cz[j] - track.cz[i]
        val t = (((x - track.cx[i]) * dx + (z - track.cz[i]) * dz) /
            max(0.0001f, dx * dx + dz * dz)).coerceIn(0f, 1f)
        val tx = track.tx[i] + (track.tx[j] - track.tx[i]) * t
        val tz = track.tz[i] + (track.tz[j] - track.tz[i]) * t
        val inv = 1f / sqrt(max(tx * tx + tz * tz, 0.0001f))
        GLES30.glUniform2f(mEnvRot, tx * inv, tz * inv)
    }

    private fun bindCarSurface(assembly: CarAssembly, subject: Int) {
        GLES30.glUniform1i(mSubject, subject)
        GLES30.glUniformMatrix4fv(mBodyToWorld, 1, false, assembly.rootNode.worldMatrix, 0)
        val rigs = assembly.wheelRigs
        val fl = rigs[WheelId.FL.index]
        val fr = rigs[WheelId.FR.index]
        val rl = rigs[WheelId.RL.index]
        val rr = rigs[WheelId.RR.index]
        GLES30.glUniform4f(mFrontArch, abs(fl.mountNode.posX),
            (fl.mountNode.posY + fr.mountNode.posY + fl.knuckleNode.posY + fr.knuckleNode.posY) * 0.5f,
            fl.mountSpec.mountZ, fl.mountSpec.radius)
        GLES30.glUniform4f(mRearArch, abs(rl.mountNode.posX),
            (rl.mountNode.posY + rr.mountNode.posY + rl.knuckleNode.posY + rr.knuckleNode.posY) * 0.5f,
            rl.mountSpec.mountZ, rl.mountSpec.radius)
    }

    private fun drawModelList(
        items: List<DrawItem>,
        transparentPass: Boolean,
        camX: Float,
        camY: Float,
        camZ: Float,
        isLocalCar: Boolean = true
    ) {
        val count = items.size
        if (count == 0) return

        var lastTex0 = -1
        var lastTex1 = -1
        var lastTex2 = -1
        var lastTex4 = -1
        var lastTex5 = -1
        var lastTex6 = -1
        var lastDoubleSided = false
        var lastMat: MaterialRuntime? = null
        var lastFpvGlassFlag = -1f
        val isFpv = isLocalCar && orbitalCamera.isFirstPerson

        if (transparentPass) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            // Стабильная сортировка прозрачных деталей по слою и удалению от камеры (back-to-front, без аллокаций)
            if (transOrder.size < count) {
                transOrder = IntArray(count)
                transDepthSq = FloatArray(count)
            }
            for (i in 0 until count) {
                val it = items[i]
                val wm = it.node.worldMatrix
                val m = it.part.mesh
                val wx = wm[0] * m.centerX + wm[4] * m.centerY + wm[8] * m.centerZ + wm[12]
                val wy = wm[1] * m.centerX + wm[5] * m.centerY + wm[9] * m.centerZ + wm[13]
                val wz = wm[2] * m.centerX + wm[6] * m.centerY + wm[10] * m.centerZ + wm[14]
                val dx = wx - camX; val dy = wy - camY; val dz = wz - camZ
                transOrder[i] = i
                transDepthSq[i] = dx * dx + dy * dy + dz * dz
            }
            for (k in 1 until count) {
                val keyIdx = transOrder[k]
                val keyLayer = items[keyIdx].part.material.transparentLayer
                val keyDist = transDepthSq[keyIdx]
                var j = k - 1
                while (j >= 0) {
                    val cmpIdx = transOrder[j]
                    val cmpLayer = items[cmpIdx].part.material.transparentLayer
                    val cmpDist = transDepthSq[cmpIdx]
                    // Сначала меньший слой (стёкла кабины -> внешние колпаки -> светящиеся линзы), внутри слоя — от дальних к ближним
                    val moveRight = (cmpLayer > keyLayer) || (cmpLayer == keyLayer && cmpDist < keyDist)
                    if (!moveRight) break
                    transOrder[j + 1] = cmpIdx
                    j--
                }
                transOrder[j + 1] = keyIdx
            }
        } else {
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glDepthMask(true)
        }
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glFrontFace(GLES30.GL_CCW)

        for (step in 0 until count) {
            val item = items[if (transparentPass) transOrder[step] else step]
            val node = item.node
            if (!node.visible) continue
            val part = item.part
            val mesh = part.mesh

            // В виде от 1 лица отсекаем узлы авто за спиной водителя (задние колёса, бампер, багажник, выхлоп)
            if (isFpv && mesh.boundRadius > 0f) {
                val wm = node.worldMatrix
                val wx = wm[0] * mesh.centerX + wm[4] * mesh.centerY + wm[8] * mesh.centerZ + wm[12]
                val wy = wm[1] * mesh.centerX + wm[5] * mesh.centerY + wm[9] * mesh.centerZ + wm[13]
                val wz = wm[2] * mesh.centerX + wm[6] * mesh.centerY + wm[10] * mesh.centerZ + wm[14]
                if (!frustum.isSphereVisible(wx, wy, wz, mesh.boundRadius * 1.15f)) continue
            }

            val mat = part.material
            val isFpvCabinGlass = isFpv && mat.materialClass == 2 && mat.alphaMode == AlphaMode.BLEND && mat.transparentLayer == 0
            val fpvFlag = if (isFpvCabinGlass) 1f else 0f

            if (mat !== lastMat || fpvFlag != lastFpvGlassFlag) {
                lastMat = mat
                lastFpvGlassFlag = fpvFlag

                if (mat.doubleSided != lastDoubleSided) {
                    if (mat.doubleSided) GLES30.glDisable(GLES30.GL_CULL_FACE)
                    else GLES30.glEnable(GLES30.GL_CULL_FACE)
                    lastDoubleSided = mat.doubleSided
                }

                if (mat.textureId != lastTex0) {
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.textureId)
                    lastTex0 = mat.textureId
                }

                val hasMr = mat.hasMetallicRoughnessTex && mat.metallicRoughnessTexId != 0
                if (hasMr && mat.metallicRoughnessTexId != lastTex1) {
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.metallicRoughnessTexId)
                    lastTex1 = mat.metallicRoughnessTexId
                }
                val hasNm = mat.hasNormalTex && mat.normalTexId != 0
                if (hasNm && mat.normalTexId != lastTex2) {
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.normalTexId)
                    lastTex2 = mat.normalTexId
                }
                val hasOc = mat.hasOcclusionTex && mat.occlusionTexId != 0
                if (hasOc && mat.occlusionTexId != lastTex4) {
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.occlusionTexId)
                    lastTex4 = mat.occlusionTexId
                }
                val hasEm = mat.hasEmissiveTex && mat.emissiveTexId != 0
                if (hasEm && mat.emissiveTexId != lastTex5) {
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.emissiveTexId)
                    lastTex5 = mat.emissiveTexId
                }
                val hasCcR = mat.hasClearcoatRoughnessTex && mat.clearcoatRoughnessTexId != 0
                if (hasCcR && mat.clearcoatRoughnessTexId != lastTex6) {
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE6)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.clearcoatRoughnessTexId)
                    lastTex6 = mat.clearcoatRoughnessTexId
                }

                GLES30.glUniform1f(mHasTex, if (mat.hasTexture) 1f else 0f)
                GLES30.glUniform1f(mHasMetalRoughTex, if (hasMr) 1f else 0f)
                GLES30.glUniform1f(mHasNormalTex, if (hasNm) 1f else 0f)
                GLES30.glUniform1f(mNormalScale, mat.normalScale)
                GLES30.glUniform1f(mHasOcclusionTex, if (hasOc) 1f else 0f)
                GLES30.glUniform1f(mOcclusionStrength, mat.occlusionStrength)
                GLES30.glUniform1f(mHasEmissiveTex, if (hasEm) 1f else 0f)
                GLES30.glUniform1f(mHasClearcoatRoughTex, if (hasCcR) 1f else 0f)
                GLES30.glUniform2f(mClearcoatUvScale, mat.clearcoatUvScaleX, mat.clearcoatUvScaleY)
                GLES30.glUniform1f(mDetailUvScale, mat.detailUvScale)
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
                val effOpacity = if (isFpvCabinGlass) min(mat.opacity, 0.10f) else mat.opacity
                GLES30.glUniform1f(mOpacity, effOpacity)
                GLES30.glUniform1f(mMetallic, mat.metallic)
                GLES30.glUniform1f(mRoughness, mat.roughness)
                GLES30.glUniform1f(mClearcoat, mat.clearcoat)
                GLES30.glUniform1f(mClearcoatRoughness, mat.clearcoatRoughness)
                GLES30.glUniform1f(mIsCarPaint, if (mat.isCarPaint) 1f else 0f)
                GLES30.glUniform1i(mMatClass, mat.materialClass)
                GLES30.glUniform1f(mFpvGlass, fpvFlag)
                GLES30.glUniform3f(
                    mEmissive,
                    mat.emissiveColor[0] * mat.emissiveStrength,
                    mat.emissiveColor[1] * mat.emissiveStrength,
                    mat.emissiveColor[2] * mat.emissiveStrength
                )
                GLES30.glUniform1f(mUnlitNightMix, mat.unlitNightMix)
            }

            GLES30.glUniformMatrix4fv(mModel, 1, false, node.worldMatrix, 0)
            GLES30.glUniform3f(
                mEmissiveBoost,
                node.emissiveBoostColor[0] * node.emissiveBoost,
                node.emissiveBoostColor[1] * node.emissiveBoost,
                node.emissiveBoostColor[2] * node.emissiveBoost
            )

            mesh.draw()
        }
        if (lastFpvGlassFlag > 0.5f) {
            GLES30.glUniform1f(mFpvGlass, 0f)
        }

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
    }

    private fun drawLandmarkPart(mesh: IndexedMesh, mat: MaterialRuntime, worldMat: FloatArray) {
        if (mat.doubleSided) GLES30.glDisable(GLES30.GL_CULL_FACE) else GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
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
        GLES30.glUniform1f(mClearcoatRoughness, mat.clearcoatRoughness)
        GLES30.glUniform3f(
            mEmissive,
            mat.emissiveColor[0] * mat.emissiveStrength,
            mat.emissiveColor[1] * mat.emissiveStrength,
            mat.emissiveColor[2] * mat.emissiveStrength
        )
        GLES30.glUniform3f(mEmissiveBoost, 0f, 0f, 0f)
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

        // В 3D-гараже сужаем орто-каскад до 7.5м прямо вокруг машины — в 3-4 раза выше плотность текселей теней деталей кузова!
        val inGarage = (gameMode == GameMode.GARAGE)
        val ext = if (inGarage) min(quality.shadowExtent, 7.5f) else quality.shadowExtent
        val chunkR = ext + 18f
        val batchR = ext + 12f
        val propR = ext + 14f
        val propR2 = propR * propR

        val cfx = sin(car.h); val cfz = cos(car.h)
        val ahead = if (inGarage) 0f else 8f
        val centerX = car.x + cfx * ahead
        val centerZ = car.z + cfz * ahead

        // Кэшируем карту теней: в гараже и при неподвижном авто не перерисовываем Depth FBO 60 раз/сек
        val curCarId = assembly?.carId
        val curMapId = selectedMap
        val sdx = centerX - lastShadowX
        val sdz = centerZ - lastShadowZ
        val sdyaw = abs(atan2(sin(car.h - lastShadowYaw), cos(car.h - lastShadowYaw)))
        val steer = car.physics.wheels[WheelId.FL.index].steerAngle
        val tolerance = shadowMapper.texelMeters * 0.42f
        val stationaryReuse = !shadowCacheDirty &&
            lastShadowCarId == curCarId &&
            lastShadowMapId == curMapId &&
            lastShadowInGarage == inGarage &&
            lastShadowMapSize == quality.shadowMapSize &&
            abs(lastShadowExt - ext) < 0.01f &&
            abs(car.y - lastShadowY) < tolerance &&
            abs(car.physics.pitch - lastShadowPitch) < 0.002f &&
            abs(car.physics.roll - lastShadowRoll) < 0.003f &&
            abs(steer - lastShadowSteer) < 0.012f &&
            sdx * sdx + sdz * sdz < tolerance * tolerance && sdyaw < 0.002f
        if (stationaryReuse) return

        lastShadowX = centerX
        lastShadowZ = centerZ
        lastShadowYaw = car.h
        lastShadowY = car.y
        lastShadowPitch = car.physics.pitch
        lastShadowRoll = car.physics.roll
        lastShadowSteer = steer
        lastShadowExt = ext
        lastShadowMapSize = quality.shadowMapSize
        lastShadowCarId = curCarId
        lastShadowMapId = curMapId
        lastShadowInGarage = inGarage
        shadowCacheDirty = false

        shadowMapper.updateLightMatrix(centerX, centerZ, ext, car.groundY)
        shadowMapper.beginShadowPass()

        if (world != null) {
            shadowMapper.setIdentityModel()
            val maxLod = quality.maxLodTier
            for (ci in 0 until world.chunks.size) {
                val chunk = world.chunks[ci]
                val a = chunk.aabb
                if (a.maxX < centerX - chunkR || a.minX > centerX + chunkR || a.maxZ < centerZ - chunkR || a.minZ > centerZ + chunkR) continue
                val batches = chunk.batches
                for (bi in 0 until batches.size) {
                    val b = batches[bi]
                    if (b.lodTier > maxLod) continue
                    if (b.materialType == WorldMaterialType.ROAD || b.materialType == WorldMaterialType.ROAD_HARDWARE || b.materialType == WorldMaterialType.ROAD_MARKING || b.materialType == WorldMaterialType.SIDEWALK) continue
                    val ba = b.aabb
                    if (ba.maxX < centerX - batchR || ba.minX > centerX + batchR || ba.maxZ < centerZ - batchR || ba.minZ > centerZ + batchR) continue
                    b.mesh.draw()
                }
            }
        }

        if (selectedMap == MapId.SHUTOKU_CITY && landmarkProps.loaded) {
            for (i in 0 until landmarkProps.instances.size) {
                val inst = landmarkProps.instances[i]
                val dx = inst.placement.x - centerX
                val dz = inst.placement.z - centerZ
                if (dx * dx + dz * dz > propR2) continue
                shadowMapper.setModelMatrix(inst.worldMatrix)
                val parts = inst.bundle.parts
                for (p in 0 until parts.size) parts[p].mesh.draw()
            }
        }

        if (assembly != null) {
            val items = assembly.shadowCasterList
            for (i in 0 until items.size) {
                val it = items[i]
                shadowMapper.setModelMatrix(it.node.worldMatrix)
                it.part.mesh.draw()
            }
        }

        if (selectedMap == MapId.TOUGE_PASS && tougeForest.loaded) {
            tougeForest.drawShadows(shadowMapper.lightVP, centerX, centerZ, ext)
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
        if (pendingLandmarkLoad && frameCounter >= 2 && selectedMap == MapId.SHUTOKU_CITY) {
            pendingLandmarkLoad = false
            landmarkProps.load(context.assets, texManager, track, cityTextures?.streetPropAtlas ?: texManager.whiteTexId)
            val builtWorld = cityWorld
            if (builtWorld != null && landmarkProps.lanternLights.isNotEmpty()) {
                (builtWorld.neonLights as? MutableList<WorldPointLight>)?.addAll(landmarkProps.lanternLights)
            }
            lightsCacheDirty = true
            shadowCacheDirty = true
        }
        val now = System.nanoTime()
        val dt = min((now - last) / 1e9f, 0.05f)
        val elapsed = (now - startNs) / 1e9f
        last = now

        val quality = GraphicsSettings.quality

        // Пересборка текстур и буфера bloom при смене профиля LOW / MED / HIGH / ULTRA без потери текстур пропсов!
        if (quality.texResolutionTier != activeTexTier || quality.shadowTexSize != activeShadowSize) {
            cityTextures?.release()
            val rebuilt = CityTextures(context.assets, texManager, quality.texResolutionTier, quality.shadowTexSize)
            cityTextures = rebuilt
            activeTexTier = quality.texResolutionTier
            activeShadowSize = quality.shadowTexSize
            if (landmarkProps.loaded) {
                landmarkProps.updatePropAtlasTexture(rebuilt.streetPropAtlas)
            }
            if (selectedMap == MapId.TOUGE_PASS) {
                tougeForest.ensureLoaded(context.assets, texManager, track, quality.texResolutionTier)
            }
        }
        if (usesSceneTarget(quality)) {
            postProcessor.resize(
                surfaceW, surfaceH,
                needBloom = quality.bloomEnabled,
                halfResBloom = quality.bloomHalfRes,
                bloomLevels = quality.bloomPasses,
                maxShortSide = renderCapFor(quality),
                ldrOnly = !quality.postProcessEnabled
            )
        } else if (postProcessor.ready) {
            postProcessor.releaseTargets()
        }

        // В LAN-режиме клиент автоматически подхватывает карту хоста
        if (lan.mode == LanMode.CLIENT && lan.connectedToHost) {
            val hMap = lan.hostMapId
            if (hMap != selectedMap && pendingMapId == null) {
                selectedMap = hMap
                pendingMapId = hMap
            }
        }

        val nextMapId = pendingMapId
        if (nextMapId != null) {
            pendingMapId = null
            cityWorld?.release()
            cityWorld = null
            synchronized(trackCopyLock) {
                track.loadMap(nextMapId)
            }
            hudTrackVersion++
            tunnelLight = Float.NaN
            cityWorld = if (nextMapId == MapId.TOUGE_PASS) TougeBuilder.build(track) else CityBuilder.build(track)
            if (nextMapId == MapId.TOUGE_PASS) {
                tougeForest.ensureLoaded(context.assets, texManager, track, quality.texResolutionTier)
            } else if (!landmarkProps.loaded) {
                pendingLandmarkLoad = true
            }
            Input.clearAll()
            car.reset(currentSpawnSlot())
            physicsAccumulator = 0f
            driftEffects.reset()
            sparksEffect.reset()
            exhaustFlame.reset()
            lightsCacheDirty = true
            shadowCacheDirty = true
            carAssembly?.syncFromPhysics(car.physics, braking = false, reversing = false, headlightsOn = true, dt = 0.016f)
            if (gameMode == GameMode.GARAGE) {
                orbitalCamera.enterGarage(car.h)
            } else {
                orbitalCamera.resetToDriving(car.h)
            }
        }

        val nextCarId = pendingCarId
        if (nextCarId != null) {
            pendingCarId = null
            loadSelectedCar(CarCatalog.byId(nextCarId))
            shadowCacheDirty = true
            if (gameMode == GameMode.GARAGE) {
                orbitalCamera.enterGarage(car.h)
            }
        }
        if (pendingEnterGarage) {
            pendingEnterGarage = false
            Input.clearAll()
            car.reset()
            physicsAccumulator = 0f
            driftEffects.reset()
            sparksEffect.reset()
            exhaustFlame.reset()
            orbitalCamera.enterGarage(car.h)
        }
        if (pendingStartDrive) {
            pendingStartDrive = false
            Input.clearAll()
            car.reset(currentSpawnSlot())
            physicsAccumulator = 0f
            driftEffects.reset()
            sparksEffect.reset()
            exhaustFlame.reset()
            orbitalCamera.resetToDriving(car.h)
        }

        if (techTuningDirty) applyLocalTech(carAssembly?.carId ?: selectedCar.id)
        if (tuningDirty) {
            tuningDirty = false
            applyActiveTuningTo(carAssembly, selectedCar.id)
            shadowCacheDirty = true
            lightsCacheDirty = true
        }

        if (gameMode == GameMode.GARAGE) {
            carAssembly?.syncFromPhysics(car.physics, braking = false, reversing = false, headlightsOn = true, dt = dt)
            sound.updateFromGame(
                car = car,
                gasPressed = false,
                handbrakePressed = false,
                flameInt = 0f,
                dt = dt,
                carId = selectedCar.id
            )
        } else {
            if (Input.reset) {
                car.reset(currentSpawnSlot())
                physicsAccumulator = 0f
                driftEffects.reset()
                sparksEffect.reset()
                exhaustFlame.reset()
                orbitalCamera.resetToDriving(car.h)
                Input.reset = false
            }
            if (!hudEditPaused || lan.isActive) {
                val fixedDt = 1f / 240f
                physicsAccumulator = min(physicsAccumulator + dt, fixedDt * 12f)
                var substeps = 0
                while (physicsAccumulator >= fixedDt && substeps < 12) {
                    car.update(fixedDt)
                    physicsAccumulator -= fixedDt
                    substeps++
                }
            }

            val gasActive = Input.gas && !car.isBraking && !car.isReversing
            carAssembly?.syncFromPhysics(car.physics, car.isBraking, car.isReversing, headlightsOn = true, dt = dt)
            exhaustFlame.update(dt, car, gasActive, carAssembly?.rootNode?.worldMatrix)

            sound.updateFromGame(
                car = car,
                gasPressed = gasActive,
                handbrakePressed = Input.drift,
                flameInt = exhaustFlame.flameIntensity,
                dt = dt,
                carId = selectedCar.id
            )

            driftEffects.update(dt, car.physics, quality, localRoadHeight)
            sparksEffect.update(dt, car.physics, track, car.nearestIdx)
        }

        // LAN-обмен: отправляем позу локального авто и получаем интерполированные позы соперников
        if (lan.isActive) {
            val flW = car.physics.wheels[WheelId.FL.index]
            lan.publishLocalState(
                carId = selectedCar.id,
                mapId = selectedMap,
                x = car.x, y = car.y, z = car.z,
                vx = car.vx, vz = car.vz,
                yaw = car.h, pitch = car.physics.pitch, roll = car.physics.roll,
                steerRad = flW.steerAngle,
                wheelSpinRad = flW.spinAngle,
                braking = car.isBraking,
                reversing = car.isReversing,
                inDriving = (gameMode == GameMode.DRIVING),
                driftDeg = car.driftAngleDeg,
                smokeIntensity = if (gameMode == GameMode.DRIVING) driftEffects.localSmokeIntensity else 0f,
                flameIntensity = if (gameMode == GameMode.DRIVING) exhaustFlame.flameIntensity else 0f,
                flameLength = exhaustFlame.currentFlameLength,
                paintIsStock = tmpPaintCfg.isStock,
                paintFinishId = tmpPaintCfg.finish.id,
                paintColorInt = tmpPaintCfg.toSrgbColorInt(),
                stance = tmpPaintCfg.stance,
                details = tmpPaintCfg.details
            )
            remotePoseCount = if (gameMode == GameMode.DRIVING) lan.sampleRemotePoses(remotePoses) else 0
            synchronized(remoteCopyLock) {
                hudRemoteCount = remotePoseCount
                for (ri in 0 until remotePoseCount) {
                    hudRemoteX[ri] = remotePoses[ri].x
                    hudRemoteZ[ri] = remotePoses[ri].z
                }
            }
            // Генерируем дым из-под задних колёс и следы шин для ближних соперников в LAN
            if (gameMode == GameMode.DRIVING && remotePoseCount > 0) {
                for (ri in 0 until remotePoseCount) {
                    val rp = remotePoses[ri]
                    if (!rp.active) continue
                    val rdx = rp.x - car.x; val rdz = rp.z - car.z
                    if (rdx * rdx + rdz * rdz > 180f * 180f) continue
                    val rearHalfTrack = when (rp.carId) {
                        CarId.DODGE_CHALLENGER -> 0.90f
                        CarId.TOYOTA_SUPRA -> 0.83f
                        else -> 0.81f
                    }
                    val rearWheelZ = when (rp.carId) {
                        CarId.DODGE_CHALLENGER -> -1.46f
                        CarId.TOYOTA_SUPRA -> -1.28f
                        else -> -1.34f
                    }
                    remoteRoadIndex = if (track.hasElevation) track.nearest(rp.x, rp.z) else 0
                    driftEffects.emitRemoteDrift(
                        dt = dt,
                        slot = rp.slot,
                        carX = rp.x,
                        carZ = rp.z,
                        carVx = rp.vx,
                        carVz = rp.vz,
                        carYaw = rp.yaw,
                        rearHalfTrack = rearHalfTrack,
                        rearWheelZ = rearWheelZ,
                        smokeIntensity = rp.smokeIntensity,
                        braking = rp.braking,
                        quality = quality,
                        surfaceHeightAt = remoteRoadHeight
                    )
                }
            }
        } else {
            remotePoseCount = 0
            if (hudRemoteCount != 0) {
                synchronized(remoteCopyLock) { hudRemoteCount = 0 }
            }
        }

        orbitalCamera.update(dt, elapsed, car, track, quality)
        val ex = orbitalCamera.eyeX
        val ey = orbitalCamera.eyeY
        val ez = orbitalCamera.eyeZ
        val tx = orbitalCamera.lookX
        val ty = orbitalCamera.lookY
        val tz = orbitalCamera.lookZ
        val fov = orbitalCamera.fovDeg
        val nearPlane = if (orbitalCamera.isFirstPerson) 0.08f else 0.35f
        val farPlane = if (selectedMap == MapId.TOUGE_PASS) 2350f else 980f
        Matrix.perspectiveM(proj, 0, fov, aspect, nearPlane, farPlane)
        Matrix.setLookAtM(view, 0, ex, ey, ez, tx, ty, tz, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        frustum.extractFromVP(vp)

        // 0. Проход динамической карты теней (512 / 1024 / 2048px)
        renderShadowPass(cityWorld, carAssembly, quality)

        val usePost = usesSceneTarget(quality) && postProcessor.ready
        // Линейный HDR выводится в буфер ТОЛЬКО если активен float HDR FBO (никогда не пишем линейный HDR в 8-бит RGBA8!)
        val sceneHdr = usePost && postProcessor.isHdrFbo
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

        // Баланс белого одинаков для прямого LDR и HDR. В гараже сохраняем нейтральные оттенки краски.
        val ev = quality.exposure
        val garageLight = gameMode == GameMode.GARAGE
        val mountainLight = selectedMap == MapId.TOUGE_PASS
        frameExposure[0] = ev * (if (garageLight) 1.04f else if (mountainLight) 1.01f else 0.96f)
        frameExposure[1] = ev * (if (garageLight) 1.04f else 1f)
        frameExposure[2] = ev * (if (garageLight) 1.04f else if (mountainLight) 1.02f else 1.055f)

        // 1. Ночное небо
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glUseProgram(skyProg)
        GLES30.glUniform3f(uSkyFwd, fwdX, fwdY, fwdZ)
        GLES30.glUniform3f(uSkyRight, rX, 0f, rZ)
        GLES30.glUniform3f(uSkyUp, uX, uY, uZ)
        GLES30.glUniform1f(uSkyTanFov, tan(Math.toRadians(fov * 0.5)).toFloat())
        GLES30.glUniform1f(uSkyAspect, aspect)
        GLES30.glUniform1f(uSkyTime, elapsed)
        GLES30.glUniform1i(skyTier, quality.tierIndex)
        GLES30.glUniform1f(uSkyHdr, if (sceneHdr) 1f else 0f)
        GLES30.glUniform3fv(uSkyExposure, 1, frameExposure, 0)
        GLES30.glUniform1f(uSkyContrast, quality.contrast)
        GLES30.glUniform1f(uSkyIsTouge, if (selectedMap == MapId.TOUGE_PASS) 1f else 0f)
        GLES30.glBindVertexArray(skyVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        GLES30.glDepthMask(true)

        // 2. Обновляем ближайшие фонари/вывески (с кэшированием позиции)
        updateNearestLights(quality, dt)
        // Track даёт дискретные ступени по 0.25. Сглаживаем только визуальный
        // переход через портал, не меняя карту, звук и состояние машины.
        val tunnelTarget = car.tunnelFactor
        tunnelLight = if (tunnelLight.isNaN() || gameMode == GameMode.GARAGE) tunnelTarget
            else tunnelLight + (tunnelTarget - tunnelLight) * (dt / (0.064f + dt))
        val tunnelFac = tunnelLight
        val ct = cityTextures
        val world = cityWorld
        val assembly = carAssembly
        updateLightPose(assembly)
        val isFpvFrame = orbitalCamera.isFirstPerson
        var modelUniformsUploaded = false

        fun bindModelProgramFrame() {
            GLES30.glUseProgram(modelProg)
            if (!modelUniformsUploaded) {
                modelUniformsUploaded = true
                GLES30.glUniformMatrix4fv(mVP, 1, false, vp, 0)
                GLES30.glUniform3f(mCam, ex, ey, ez)
                GLES30.glUniform1i(mLampCount, lampSet.size)
                GLES30.glUniform1i(mNeonCount, neonSet.size)
                GLES30.glUniform1i(mQualityTier, quality.tierIndex)
                GLES30.glUniform1f(mTunnelFactor, tunnelFac)
                GLES30.glUniform3fv(mLamps, 8, lampPosBuf, 0)
                GLES30.glUniform3fv(mLampCols, 8, lampColBuf, 0)
                GLES30.glUniform3fv(mNeonPos, 6, neonPosBuf, 0)
                GLES30.glUniform3fv(mNeonCol, 6, neonColBuf, 0)
                GLES30.glUniform3fv(mHeadL, 1, beamL, 0)
                GLES30.glUniform3fv(mHeadR, 1, beamR, 0)
                GLES30.glUniform3fv(mHeadDir, 1, beamForward, 0)
                GLES30.glUniform3fv(mHeadLeft, 1, beamLeft, 0)
                GLES30.glUniform3fv(mTailPos, 1, tailCenter, 0)
                GLES30.glUniform1f(mBrake, if (car.isBraking) 1f else 0f)
                GLES30.glUniform3f(mFlamePos, exhaustFlame.worldTipX, exhaustFlame.worldTipY, exhaustFlame.worldTipZ)
                GLES30.glUniform1f(mFlameInt, exhaustFlame.flameIntensity)
                GLES30.glUniformMatrix4fv(mLightVP, 1, false, shadowMapper.lightVP, 0)
                GLES30.glUniform1f(mShadowEnabled, if (shadowMapper.ready) 1f else 0f)
                GLES30.glUniform2f(mShadowTexel, shadowMapper.texelUv, shadowMapper.texelMeters)
                GLES30.glUniform1i(mShadowPcfMode, quality.shadowPcfMode)
                GLES30.glUniform1f(mHdr, if (sceneHdr) 1f else 0f)
                GLES30.glUniform3fv(mExposure, 1, frameExposure, 0)
                GLES30.glUniform1f(mTime, elapsed)
                GLES30.glUniform1f(mContrast, quality.contrast)

                val envMip = ct?.carEnvMaxMip ?: 0f
                val segIdx = car.nearestIdx.coerceIn(0, track.n - 1)
                GLES30.glUniform1f(mEnvMaxMip, envMip)
                bindRoadAxis(car.x, car.z, segIdx)
                GLES30.glUniform1f(mCarGroundY, car.groundY)
                GLES30.glUniform1f(mIsTouge, if (selectedMap == MapId.TOUGE_PASS) 1f else 0f)
            }

            val mShTex = shadowMapper.bindTexId
            if (mShTex != 0) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mShTex)
            }
            val envCubeId = if (selectedMap == MapId.TOUGE_PASS) {
                ct?.tougeEnvCube ?: texManager.fallbackCubeTexId
            } else {
                ct?.carEnvCube ?: texManager.fallbackCubeTexId
            }
            if (envCubeId != 0) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE7)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, envCubeId)
            }
            val fallback2D = texManager.whiteTexId
            if (fallback2D != 0) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE1); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fallback2D)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE2); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fallback2D)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE4); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fallback2D)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE5); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fallback2D)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE6); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fallback2D)
            }
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        }

        // В виде от 1 лица рисуем непрозрачный кокпит/капот/стойки ДО города -> аппаратный Early-Z отбрасывает ~45% перекрытых пикселей мира!
        if (isFpvFrame && assembly != null) {
            bindModelProgramFrame()
            bindCarSurface(assembly, 1)
            drawModelList(assembly.opaqueDrawList, transparentPass = false, camX = ex, camY = ey, camZ = ez)
            GLES30.glBindVertexArray(0)
        }

        // 3. Город / горный перевал Touge, детализированный асфальт, инстансированный хвойный лес и следы/тень
        if (world != null && ct != null) {
            drawWorld(world, ct, quality, sceneHdr, tunnelFac, ex, ey, ez, elapsed)

            if (selectedMap == MapId.TOUGE_PASS && tougeForest.loaded) {
                tougeForest.prepareVisible(ex, ey, ez, frustum, quality)
                tougeForest.draw(
                    vp = vp,
                    camX = ex, camY = ey, camZ = ez,
                    elapsed = elapsed,
                    quality = quality,
                    exposure = frameExposure,
                    lampCount = lampSet.size,
                    tunnelFac = tunnelFac,
                    lampPosBuf = lampPosBuf,
                    lampColBuf = lampColBuf,
                    headLX = beamL[0], headLY = beamL[1], headLZ = beamL[2],
                    headRX = beamR[0], headRY = beamR[1], headRZ = beamR[2],
                    headDirX = beamForward[0], headDirY = beamForward[1], headDirZ = beamForward[2],
                    headLeftX = beamLeft[0], headLeftY = beamLeft[1], headLeftZ = beamLeft[2],
                    shadowMapper = shadowMapper,
                    sceneHdr = sceneHdr
                )
            }

            val wFl = car.physics.wheels[WheelId.FL.index].config
            val wRl = car.physics.wheels[WheelId.RL.index].config
            val shSpc = selectedCar
            val shScaleX = if (shSpc.id == CarId.DODGE_CHALLENGER) 1.14f else 1.0f
            val shScaleZ = if (shSpc.id == CarId.DODGE_CHALLENGER) 1.12f else 1.0f
            driftEffects.drawGroundOverlays(
                vp = vp,
                carX = car.x,
                carZ = car.z,
                carYaw = car.h,
                shadowTexId = ct.carShadowTex,
                hdrOutput = sceneHdr,
                drawSkids = quality.skidMarks,
                carY = car.y + tmpPaintCfg.stance.rideHeightM,
                wheelFrontX = kotlin.math.abs(wFl.mountX) + tmpPaintCfg.stance.frontOffsetM,
                wheelFrontZ = wFl.mountZ,
                wheelRearX = kotlin.math.abs(wRl.mountX) + tmpPaintCfg.stance.rearOffsetM,
                wheelRearZ = wRl.mountZ,
                bodyScaleX = shScaleX,
                bodyScaleZ = shScaleZ,
                carGroundY = car.groundY,
                surfaceHeightAt = localRoadHeight
            )

            // Лёгкие контактные тени под машинами соперников в LAN
            if (gameMode == GameMode.DRIVING && remotePoseCount > 0) {
                for (ri in 0 until remotePoseCount) {
                    val rp = remotePoses[ri]
                    if (!rp.active) continue
                    val rdx = rp.x - ex; val rdz = rp.z - ez
                    if (rdx * rdx + rdz * rdz > 220f * 220f) continue
                    if (!frustum.isSphereVisible(rp.x, rp.y + 0.8f, rp.z, 3.5f)) continue
                    remoteRoadIndex = if (track.hasElevation) track.nearest(rp.x, rp.z) else 0
                    val rGroundY = track.surfaceHeightNear(rp.x, rp.z, remoteRoadIndex)
                    val rScX = if (rp.carId == CarId.DODGE_CHALLENGER) 1.14f else 1.0f
                    val rScZ = if (rp.carId == CarId.DODGE_CHALLENGER) 1.12f else 1.0f
                    driftEffects.drawContactShadowOnly(
                        vp = vp,
                        carX = rp.x, carZ = rp.z, carYaw = rp.yaw,
                        shadowTexId = ct.carShadowTex,
                        carY = rp.y + rp.stance.rideHeightM,
                        carGroundY = rGroundY,
                        bodyScaleX = rScX,
                        bodyScaleZ = rScZ,
                        surfaceHeightAt = remoteRoadHeight
                    )
                }
            }
        }

        // 4. Уличные объекты и активный автомобиль (Skyline R34 / Supra MK4 / Dodge Challenger)
        if (assembly != null || landmarkProps.loaded) {
            bindModelProgramFrame()

            // Уличные объекты (столбы, знаки, светофоры, автоматы) получают направленный свет фар
            GLES30.glUniform1f(mHasMetalRoughTex, 0f)
            GLES30.glUniform1f(mHasNormalTex, 0f)
            GLES30.glUniform1f(mNormalScale, 1f)
            GLES30.glUniform1f(mHasOcclusionTex, 0f)
            GLES30.glUniform1f(mOcclusionStrength, 1f)
            GLES30.glUniform1f(mHasEmissiveTex, 0f)
            GLES30.glUniform1f(mHasClearcoatRoughTex, 0f)
            GLES30.glUniform2f(mClearcoatUvScale, 1f, 1f)
            GLES30.glUniform1f(mDetailUvScale, 1f)
            GLES30.glUniform1f(mIsCarPaint, 0f)
            GLES30.glUniform1i(mMatClass, 0)
            GLES30.glUniform1f(mFpvGlass, 0f)
            if (selectedMap == MapId.SHUTOKU_CITY) {
                GLES30.glUniform1i(mSubject, 0)
                drawLandmarks(quality, ex, ez)
            }

            if (assembly != null) {
                System.arraycopy(assembly.chassisGroup.worldMatrix, 0, localRootMatrixCopy, 0, 16)
                bindCarSurface(assembly, if (garageLight) 3 else 1)
                if (!isFpvFrame) {
                    drawModelList(assembly.opaqueDrawList, transparentPass = false, camX = ex, camY = ey, camZ = ez, isLocalCar = true)
                }
                drawModelList(assembly.transparentDrawList, transparentPass = true, camX = ex, camY = ey, camZ = ez, isLocalCar = true)
            }

            for (ri in remoteRendered.indices) remoteRendered[ri] = false

            // Отрисовка машин соперников в LAN (переиспользуем модели из assemblyPool без дублирования VRAM!)
            if (gameMode == GameMode.DRIVING && remotePoseCount > 0) {
                var sharedLocalTouched = false
                for (ri in 0 until remotePoseCount) {
                    val rp = remotePoses[ri]
                    if (!rp.active) continue
                    val rdx = rp.x - ex; val rdz = rp.z - ez
                    if (rdx * rdx + rdz * rdz > 260f * 260f) continue
                    if (!frustum.isSphereVisible(rp.x, rp.y + 0.9f, rp.z, 3.6f)) continue

                    val rAsm = obtainCarAssembly(rp.carId) ?: continue
                    if (rAsm === assembly) sharedLocalTouched = true
                    rAsm.applyPaint(
                        isStock = rp.paintIsStock,
                        linR = CarPaintConfig.srgbByteToLinear(rp.paintR),
                        linG = CarPaintConfig.srgbByteToLinear(rp.paintG),
                        linB = CarPaintConfig.srgbByteToLinear(rp.paintB),
                        finish = rp.paintFinish,
                        whiteTexId = texManager.whiteTexId
                    )
                    rp.stance.applyTo(rAsm)
                    val details = rp.details
                    rAsm.applyDetails(details.rimColorIdx, details.caliperColorIdx, details.windowTintPct, texManager.whiteTexId)
                    rAsm.syncFromNetwork(
                        x = rp.x, y = rp.y, z = rp.z,
                        yawRad = rp.yaw, pitchRad = rp.pitch, rollRad = rp.roll,
                        steerRad = rp.steerRad, wheelSpinRad = rp.wheelSpinRad,
                        braking = rp.braking, reversing = rp.reversing, headlightsOn = rp.headlightsOn
                    )
                    System.arraycopy(rAsm.chassisGroup.worldMatrix, 0, remoteRootMatrices[ri], 0, 16)
                    remoteRendered[ri] = true

                    val rGroundY = if (track.hasElevation) track.surfaceHeight(rp.x, rp.z) else 0f
                    GLES30.glUniform1f(mCarGroundY, rGroundY)
                    // Машина соперника освещается вашими фарами при парном дрифте!
                    bindCarSurface(rAsm, 2)
                    drawModelList(rAsm.opaqueDrawList, transparentPass = false, camX = ex, camY = ey, camZ = ez, isLocalCar = false)
                    drawModelList(rAsm.transparentDrawList, transparentPass = true, camX = ex, camY = ey, camZ = ez, isLocalCar = false)
                }
                if (sharedLocalTouched && assembly != null) {
                    applyActiveTuningTo(assembly, selectedCar.id)
                    assembly.syncFromPhysics(car.physics, car.isBraking, car.isReversing, headlightsOn = true, dt = 0f)
                }
            }
            GLES30.glBindVertexArray(0)
        }

        // 5. Короткие синие вспышки пламени из выхлопной трубы (свои + соперников в LAN) + искры от столкновений
        if (assembly != null) {
            exhaustFlame.draw(vp, localRootMatrixCopy, elapsed, sceneHdr)
        }
        if (gameMode == GameMode.DRIVING && remotePoseCount > 0) {
            for (ri in 0 until remotePoseCount) {
                if (!remoteRendered[ri]) continue
                val rp = remotePoses[ri]
                if (rp.flameIntensity > 0.02f) {
                    exhaustFlame.drawForSpec(
                        vp = vp,
                        carWorldMatrix = remoteRootMatrices[ri],
                        spec = CarCatalog.byId(rp.carId),
                        intensity = rp.flameIntensity,
                        length = rp.flameLength,
                        elapsed = elapsed,
                        hdrOutput = sceneHdr,
                        phaseOffset = ri * 1.13f
                    )
                }
            }
        }
        sparksEffect.draw(vp, ex, ey, ez, sceneHdr)

        // 6. Объёмный вращающийся дым дрифта и торможения
        if (ct != null && quality.driftParticles) {
            driftEffects.drawSmoke(
                vp = vp,
                camX = ex, camY = ey, camZ = ez,
                camRightX = rX, camRightY = 0f, camRightZ = rZ,
                camUpX = uX, camUpY = uY, camUpZ = uZ,
                tailLX = tailCenter[0] + beamLeft[0] * tailHalf,
                tailLY = tailCenter[1] + beamLeft[1] * tailHalf,
                tailLZ = tailCenter[2] + beamLeft[2] * tailHalf,
                tailRX = tailCenter[0] - beamLeft[0] * tailHalf,
                tailRY = tailCenter[1] - beamLeft[1] * tailHalf,
                tailRZ = tailCenter[2] - beamLeft[2] * tailHalf,
                lamp0X = lampPosBuf[0], lamp0Y = lampPosBuf[1], lamp0Z = lampPosBuf[2],
                lamp0R = lampColBuf[0], lamp0G = lampColBuf[1], lamp0B = lampColBuf[2],
                lamp1X = lampPosBuf[3], lamp1Y = lampPosBuf[4], lamp1Z = lampPosBuf[5],
                lamp1R = lampColBuf[3], lamp1G = lampColBuf[4], lamp1B = lampColBuf[5],
                flameX = exhaustFlame.worldTipX,
                flameY = exhaustFlame.worldTipY,
                flameZ = exhaustFlame.worldTipZ,
                flameInt = exhaustFlame.flameIntensity,
                braking = car.isBraking,
                smokeTexId = ct.smokeSprite,
                hdrOutput = sceneHdr,
                touge = mountainLight, tunnel = tunnelFac,
                exposure = frameExposure, contrast = quality.contrast
            )
        }

        // 7. Постобработка (единый HDR-конвейер для MED/HIGH/ULTRA + пирамидальный Bloom для HIGH/ULTRA)
        if (usePost) {
            val speedFxAmt = if (quality.speedFx) ((car.speed - 32f) / 34f).coerceIn(0f, 1f) else 0f
            postProcessor.endSceneAndPresent(
                bloomEnabled = quality.bloomEnabled,
                bloomStrength = quality.bloomStrength,
                bloomThreshold = quality.bloomThreshold,
                exposure = frameExposure,
                contrast = quality.contrast,
                vignetteStrength = quality.vignetteStrength,
                speedFx = speedFxAmt,
                sharpenStrength = quality.sharpenStrength
            )
        }

        // Обновляем живую телеметрию HUD без аллокаций (спидометр + тахометр + GPS мини-карта)
        val err = loadError
        hudError = err
        if (err != null) {
            hud = err
        } else if (gameMode == GameMode.GARAGE) {
            if (hud.isNotEmpty()) hud = ""
        } else {
            val prof = selectedCar.physicsProfile
            val rpmSpan = max(1000f, prof.redlineRpm - prof.idleRpm)
            hudSpeedKmh = (car.speed * 3.6f).toInt().coerceAtLeast(0)
            hudRpmNorm = ((car.rpm - prof.idleRpm) / rpmSpan).coerceIn(0f, 1f)
            hudGear = car.gear
            hudReversing = car.isReversing
            hudLap = car.lap
            hudLapTimeSec = car.lapTime
            hudBestTimeSec = car.best
            hudDriftDeg = abs(car.driftAngleDeg).toInt()
            hudCarX = car.x
            hudCarZ = car.z
            hudCarHeading = car.h
            hudNearestIdx = car.nearestIdx
        }

        // ЖЁСТКИЙ СТАБИЛЬНЫЙ ЛОК НА 60 FPS (16.667 мс на кадр, монотонный таймер — никогда не разгоняется выше 60 FPS!)
        val frameBudgetNs = 16_666_667L
        val afterDrawNs = System.nanoTime()
        if (nextFrameDeadlineNs == 0L || afterDrawNs - nextFrameDeadlineNs > frameBudgetNs * 2L) {
            nextFrameDeadlineNs = now + frameBudgetNs
        } else {
            nextFrameDeadlineNs += frameBudgetNs
        }
        val remainNs = nextFrameDeadlineNs - afterDrawNs
        if (remainNs > 1_200_000L) {
            val sleepMs = (remainNs - 500_000L) / 1_000_000L
            if (sleepMs > 0L) {
                try {
                    Thread.sleep(sleepMs)
                } catch (_: InterruptedException) {
                }
            }
        }
        } catch (t: Throwable) {
            val msg = "RENDER ERROR: ${t.javaClass.simpleName}: ${t.message}"
            loadError = msg
            hud = msg
        }
    }
}
